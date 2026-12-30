# PLANNING — Spotify Dynamic Wallpaper Engine

Documentação técnica do estado atual. Descreve **como o sistema funciona hoje**, não como
foi construído. Uso e instalação estão no [README](README.md) e no
[README do Android](android/README.md).

Última revisão: 2026-12-30 · base: `main` @ `dfd49d0`. **Pendente:** o mascote do
desktop (#36, já na `main`) ainda não é descrito neste documento.

---

## 1. Visão geral

Troca o wallpaper (e opcionalmente a tela de bloqueio) pela capa do álbum que está tocando
no Spotify, com o nome da faixa e do artista embaixo. Duas implementações independentes, com
o mesmo comportamento e o mesmo visual:

| | Desktop | Android |
|---|---|---|
| Linguagem | Python 3.11+ | Kotlin 2.4 (JVM 17) |
| Plataforma | Windows 10/11; Linux só no Omarchy (Hyprland), §2.8 | Android 8.0+ (minSdk 26, targetSdk 36, compileSdk 37) |
| Código | `main.py`, `src/` | `android/` (módulos `:core` e `:app`) |
| Interface | Ícone na bandeja (pystray no Windows, `QSystemTrayIcon` no Linux) + assistente Tkinter + janela de configurações, widget de letra e prévia do compartilhar (PySide6/Qt) | Compose: onboarding, tela principal, blocos nas Configurações rápidas (sync e tema), widgets da tela inicial (tema e letra), balão de letra sobre outros apps |
| Render | Pillow | `android.graphics.Canvas` |
| Testes | 821 (pytest; no Linux, 819 passam e 2 são pulados: um mutex Win32 real e um ícone real do pystray) | 713: 519 JUnit 5 no `:core`; 27 unitários e 167 instrumentados (contagem de `@Test`) no `:app` |

**Regra de paridade:** tudo o que é visual (cor de fundo, mesh, glow, blur, moldura, cartão)
é **portado** do desktop para o Android, não reimplementado. Os valores são conferidos contra
números gerados pelo código Python.

**Exceções (decisões do usuário):** ficam fora da regra de paridade:

| Funcionalidade | Onde | Decisão |
|---|---|---|
| "Compartilhar letra" (§2.5) | só Android | — |
| Tema fixado, seção na tela principal, bloco do tema nas Configurações rápidas e cor na notificação do sync (§2.7) | só Android | 2026-12-27 |
| Widget do tema na tela inicial (§2.7) | só Android | 2026-12-27 |
| Widget de letra sincronizada | nas duas, cada uma com o seu: desktop em Qt (§2.6), Android na tela inicial (§2.7) | 2026-12-27; substitui a de 2026-09-28 ("só no desktop") |
| Balão de letra flutuante sobre outros apps (§2.7) | só Android; o desktop tem o widget Qt e o mascote, sem porte | 2026-12-30 |
| Mascote | só desktop | — |

---

## 2. Arquitetura geral

### 2.1 Pipeline comum

```
fonte local (grátis, instantânea)       API Web do Spotify (cara, sujeita a 429)
  SMTC (Win) / MPRIS (Linux)              currently-playing + album tracks
  MediaSession (Android)
              │                                        │
              └──────────► motor de sync ◄─────────────┘
                   (Poller / SyncEngine)
                   ├─ índice faixa→álbum (LRU, persistido)
                   ├─ decide(): RENDER | NOOP | IDLE
                   ▼
             render: base do álbum (cache em disco) + texto da faixa
                   ▼
             aplicação: wallpaper do sistema / live wallpaper / tela de bloqueio
```

Invariantes nas duas plataformas:

- **A arte é sempre a imagem oficial do Spotify.** A miniatura da sessão local (SMTC, MPRIS e
  MediaSession) nunca é desenhada. Uma faixa sem álbum resolvido deixa o wallpaper como está.
- A fonte local só diz **o que** toca (identidade: `artista::título`). A API Web só é chamada
  para resolver um álbum ainda desconhecido.
- Resolver um álbum agenda a **tracklist** inteira, buscada *depois* do render (uma chamada
  por álbum). Assim, pular para outra faixa do mesmo álbum não custa chamada.
- Um 429 bloqueia **todas** as chamadas à API até o `Retry-After`, inclusive as forçadas.
- Falhas de rede usam backoff exponencial de 5 s, dobrando, com teto de 300 s.
- Se a arte salva falha ao desenhar, a faixa é esquecida do índice **uma vez**, para o link
  ser buscado de novo. Isso não vale quando o sistema recusa o wallpaper
  (`WallpaperUnavailable`, ex.: Linux sem Omarchy). Nesse caso, a faixa conta como desenhada:
  não é esquecida nem redesenhada a cada ciclo, e o aviso vai ao log uma vez (de novo só
  depois de um wallpaper aplicado). Na primeira recusa da execução, a bandeja também mostra
  uma notificação (`Poller(on_wallpaper_unavailable=...)`, uma por execução, mesmo depois de
  um sucesso): no Linux, aponta para o grupo Hyprland das configurações. Uma recusa antes de
  a bandeja aparecer espera por ela (`main._Notices`, `TrayApp.notify`); backend da bandeja
  sem notificação só loga. Um Sync now tenta de novo. No Windows, um
  `SystemParametersInfoW` recusado deixa o wallpaper velho até a próxima faixa ou o Sync now.
  A atualização da tela de bloqueio (`lockscreen.request_update`, que roda depois do
  `set_wallpaper`) também fica para depois.

### 2.2 Desktop: componentes e threads

As peças que dependem do sistema são escolhidas uma vez, pela plataforma, em
`os_integration/desktop.py`: `MediaWatcher` (fonte local), `wallpaper_backends(escolha)` (aplicação
do wallpaper) e `tray_icon_factory` (ícone da bandeja). As duas versões de cada peça têm a
mesma interface. O backend do wallpaper (`wallpaper_backend.py`, interface
`WallpaperBackend`: `available`, `next_output_path`, `apply`, `pinned_paths`) é detectado uma
vez, quando o `render_fn` é criado no start: o primeiro disponível da lista. No Windows, só
`WindowsBackend`. No Linux (`hyprland_wallpaper.linux_backends`), `wallpaper_backend`
decide: `auto` tenta Omarchy, `awww`/`swww`, `hyprpaper` e `swaybg`, nessa ordem; uma escolha
fixa é a única candidata e vence até o Omarchy. `wallpaper_command` preenchido vence os dois
(`CommandBackend`, §2.8). Sem nenhum, `NoBackend`: o render ainda desenha (a
cor do widget segue o álbum), num arquivo só, sobrescrito (`wallpaper_unapplied.png` no
cache), e `apply` levanta `WallpaperUnavailable` (§2.1). O Omarchy criado depois do start só
é visto ao reiniciar o app. O resto do Linux (resolução, tela bloqueada, instância
única, autostart, widget) decide por `sys.platform` dentro do próprio módulo (§2.8).

| Thread | Componente | Função |
|---|---|---|
| principal | `QtHost` (`lyrics_widget/qt_host.py`) | `QApplication` e o widget de letra (§2.6); bloqueia em `exec()` até Exit ou Restart |
| `tray` (daemon) | `TrayApp` (`os_integration/tray.py`) | Menu da bandeja (enxuto, ver abaixo). No Windows, o pystray processa as mensagens na thread que chama `run()`, então ele ganhou uma thread própria. No Linux, `run()` só espera o `stop()`: quem desenha o ícone é o Qt (§2.8). Quando o loop termina, pede ao Qt para sair |
| `smtc-watcher` | `SmtcWatcher` (`os_integration/smtc.py`) | Loop asyncio próprio (winsdk). Eventos SMTC (inclusive da timeline) mais uma consulta de segurança a cada 2 s. Um evento que chega com o loop já fechando é descartado (`notify_loop`). Expõe um snapshot e a última amostra de posição (`get_timeline`), cada um sob lock. Escolhe a sessão cujo id contém `spotify` **ou** `spotifast` (#16: o `spotifast.exe` é um cliente cujo id não contém "spotify"). Só Windows |
| `mpris-watcher` | `MprisWatcher` (`os_integration/mpris.py`) | Só Linux. Mesmo contrato do `SmtcWatcher` (snapshot, timeline, `wait_ready`), lendo o player MPRIS do Spotify no barramento de sessão (§2.8) |
| `poller` | `Poller` (`spotify/poller.py`) | Loop principal de sync e render |
| `lyrics` (daemon, uma por busca) | `QtHost._look_up` | Uma busca no LRCLIB, só com o widget ligado |
| `share` (daemon, uma por ação) | `ShareDialog` | Desenha, grava ou copia a imagem de compartilhar capa (§2.9) |
| `tray-clicks` (daemon) | `QtTrayIcon` | Só Linux. Roda os cliques do menu da bandeja, um de cada vez, fora da thread do Qt |

O `QtHost` é criado **antes** do Poller: no Windows, o Qt precisa definir o DPI awareness
(per-monitor v2) antes do primeiro render, que chama `SetProcessDpiAwareness`. Se o loop do
Qt termina sozinho, `main` derruba o ícone da bandeja e espera a thread `tray` por até 5 s.

Comunicação entre threads: `AppState` (`utils/app_state.py`), que guarda o status sob lock e
três `threading.Event`: `pause_event`, `force_sync_event` e `stop_event`. O Poller espera no
`force_sync_event` com timeout igual ao intervalo, então Force Sync acorda o loop na hora.

**Ciclo do Poller** (`_poll_once`):

1. Pausado → espera `poll_interval_seconds` (4 s).
2. Há snapshot da fonte local (SMTC ou MPRIS) → **caminho híbrido** (`_handle_smtc_snapshot`):
   - procura `artista::título` no `TrackAlbumStore` e nos álbuns não verificados;
   - não achou e está tocando → uma chamada à API, espaçada em pelo menos 5 s;
   - se a API ainda devolve outra faixa (ela atrasa em relação ao app), tenta de novo, até
     3 vezes. Depois disso usa o álbum mesmo assim, marcado como **não verificado** (fica só
     em memória);
   - desenha e em seguida busca a tracklist pendente.
3. Sem snapshot e com a sessão bloqueada (`is_workstation_locked`, §2.8 no Linux) → não
   chama a API.
4. Sem snapshot → consulta a API a cada `fallback_poll_interval_seconds` (25 s). Esse caminho
   cobre celular e Connect.
5. Ao fim de cada ciclo, `TrackAlbumStore.flush()` (grava só se algo mudou).

`decide()` (`spotify/state_machine.py`) é pura: nada tocando → IDLE, mesma faixa → NOOP,
senão RENDER. Se é álbum novo ou faixa nova de um álbum em cache, quem decide é a existência
do arquivo da base.

**Render** (`main._make_render_fn`):

1. Tira um `dataclasses.replace(settings)`, uma cópia, porque a bandeja e a janela de
   configurações alteram as settings em outra thread.
2. `compute_layout` usa a resolução do monitor primário: `GetSystemMetrics` com DPI-aware no
   Windows, `hyprctl monitors -j` no Linux (§2.8). Se a detecção falha, usa
   `fallback_resolution` (um ERROR no log na primeira falha, DEBUG nas seguintes). A arte
   ocupa `art_size_pct` × altura, centralizada.
3. `base_cache_key` → `album_bases/<key>.png`. Se existe e abre, reutiliza e atualiza o
   mtime. Senão obtém a arte, compõe a base, salva e poda o cache. Uma base que não abre
   (arquivo danificado) é apagada e desenhada de novo, em vez de o render falhar a cada
   faixa (#32). A base e a imagem final são gravadas ao lado (`.png.tmp`) e renomeadas
   (`os.replace`); a poda apaga `.png.tmp` deixados por um crash. A arte vem do
   `AlbumArtCache` (`graphics/art_cache.py`, #19), sob o `art_lock` dividido com o
   compartilhar capa (§2.9): a capa original e as cores do álbum ficam em
   `cache/album_art`, então mudar o estilo (chave nova) não baixa a capa nem roda o
   ColorThief de novo (ver "Cache da arte original" abaixo).
4. Copia a base e desenha título e artista por cima (com cartão de vidro opcional). Fonte:
   Segoe UI no Windows; no Linux, o arquivo que o `fc-match` devolve para `sans-serif` (e
   `sans-serif:bold`), perguntado uma vez por peso (#31). Sem fonte, a fonte vetorial do
   próprio Pillow no tamanho pedido. A cor do texto vem da média dos pixels atrás dele.
   Antes disso, `sample_widget_tint` tira a cor do quarto inferior direito da base já em
   memória (2–4 ms a 1080p, sem segunda passada do ColorThief). `render_for_now_playing` devolve essa cor, que vai para o `TintHolder` do
   widget. `base_cache_key` e o desenho não mudaram.
5. `backend.next_output_path`: no Windows, alterna entre `wallpaper_a.png` e `wallpaper_b.png`, para
   o Explorer nunca segurar lock no arquivo sendo escrito. No Linux, um arquivo novo a cada
   troca (§2.8).
6. `backend.apply`: no Windows, direto (`SystemParametersInfoW`) ou com fade
   (`IActiveDesktop`); o fade cai para o modo direto se falhar. No Linux, o link do Omarchy
   e o IPC do shell (§2.8).
7. Se `sync_lock_screen` está ligado, chama `lockscreen.request_update`. No Linux é no-op:
   a tela de bloqueio do Omarchy já lê o mesmo link (§2.8).

**Tela de bloqueio (desktop, Windows):** uma Scheduled Task `SpotifyWallpaperEngine_LockScreen` é
criada uma vez, com `/rl highest` (um prompt UAC). Cada atualização grava
`lockscreen_pending.json` e roda `schtasks /run`. A task executa `main.py --apply-lockscreen`
elevado e escreve em `HKLM\...\PersonalizationCSP`. Todo `schtasks` usa `CREATE_NO_WINDOW`.

- `ensure_task` compara o comando registrado (`schtasks /query /xml`, lido na página de
  código OEM) com o desta pasta. Se a task aponta para outra pasta, ela é **recriada** (um
  UAC): senão rodaria, com direitos de administrador, o código de outra cópia do app.
- `uninstall_task` apaga a task e, se ela sobrou (criada elevada, apagar costuma exigir UAC),
  tenta de novo elevado. Devolve `False` se ela continua lá.
- Desligar a tela de bloqueio (janela de configurações ou assistente) só grava
  `sync_lock_screen=False` depois que a task sumiu. Com o UAC recusado a opção continua
  ligada, e o assistente avisa.
- O toggle da janela ignora um segundo clique enquanto o UAC está aberto (`lock_sync_busy`).
  Ao terminar, o `update_menu` do ícone é chamado de novo (o menu é refeito quando o clique
  retorna, muito antes de o UAC ser respondido), mas nunca no lugar do erro do próprio toggle.

**Janela de configurações (#17; `src/settings_window/`):** os controles saíram do menu
da bandeja (um menu fecha a cada clique) para uma janela Qt que fica aberta. Só desktop:
exceção de paridade, porque o Android não tem bandeja.

| Peça | Papel |
|---|---|
| Menu da bandeja (`TrayApp`) | `Settings...` (também o clique esquerdo no ícone, `default=True`), `Share cover...` (habilitado só com uma faixa no wallpaper, §2.9), `Pause`/`Resume`, o item do mascote (pendente, ver o topo), `Re-authenticate` (visível só com `AppStatus.ERROR`) e `Exit` (desabilitado durante uma atualização) |
| `SettingsWindow` (`window.py`) | Grupos: reprodução (Pause, Sync now, Share cover...), estilo do wallpaper, tela de bloqueio (no Linux, só um aviso, por backend: a do Omarchy já mostra o wallpaper; com outro, ela fica com o fundo dela, §2.8), widget de letra (no Linux sem "Always on top", com um aviso, §2.8), Hyprland (só no Linux: status do Hyprland, do backend em uso, do daemon e da linha na config; "Set up Hyprland..." e "Remove integration"; seletor de `wallpaper_backend` e campo `wallpaper_command`, salvos por "Save wallpaper backend", que oferece reiniciar o app; §2.8) e app (versão, Check for updates, Re-authenticate, Setup..., Restart, Exit). Só a thread do Qt. Os controles escrevem por `StyleActions`, `LyricsWidgetControls` e `AppCommands`; um `QTimer` de 0,5 s, **só com a janela visível**, chama `refresh()`, que lê o estado vivo de volta, então mudanças feitas pela bandeja, pelo widget ou pelo updater aparecem na janela |
| `StyleActions` (`style_actions.py`) | Lógica de estilo (fundo, blur, glow, moldura, cartão de vidro, transição). Sem Qt: altera a mesma `Settings` que o render lê, grava e pede o redesenho. Só age se o valor mudou |
| `AppCommands` (`commands.py`) | Dataclass congelada de callbacks que a bandeja entrega à janela (`TrayApp.commands()`); as ações lentas (UAC, git, assistente, parada do Poller) rodam em thread própria e voltam na hora |
| `QtHost.open_settings()` | Abre a janela na thread do Qt, por sinal do `_Bridge` |

**Atualização do desktop (`os_integration/updater.py`, `update_menu.py`):** o app roda de um
clone próprio do repositório, na `main`. O botão "Check for updates" da janela faz
`git fetch` e decide (`decide`, pura): `UP_TO_DATE`, `UPDATE` (mudou `main.py`,
`requirements.txt` ou `src/`), `DOCS_ONLY` (só fast-forward) ou `BLOCKED` (não está na
`main`, há mudança local ou commit local). Um segundo clique aplica: `pip install` dos
requisitos de `origin/main` **antes** (com o Python do `.venv` do clone, `app_python`:
`.venv\Scripts\python.exe` no Windows, `.venv/bin/python` no Linux; sem venv, o que roda o
app), depois `merge --ff-only`, depois reinicia. Nada é
aplicado sem clique; falhas aparecem no rótulo do item, não no status de erro do Spotify.
Restart e Exit ficam desabilitados enquanto o pip ou o fast-forward rodam. A versão
(`abc1234 (AAAA-MM-DD)`, de `git log -1`) aparece na janela e na dica do ícone.

**Instância única (`os_integration/single_instance.py`):** no Windows, mutex
`Local\SpotifyWallpaperEngine`; no Linux, `flock` em `$XDG_RUNTIME_DIR/SpotifyWallpaperEngine.lock`
(sem `XDG_RUNTIME_DIR` absoluto, na pasta de estado). O kernel solta o `flock` quando o dono
morre, como o Windows entrega um mutex abandonado; o arquivo é aberto com close-on-exec, então
a instância nova do Restart não herda a trava da antiga. Adquirido depois do assistente. Uma segunda instância espera até 20 s (o Restart sobe a nova
antes de a antiga sair) e, se o mutex continua ocupado, encerra. Se o mutex não puder ser
criado ou esperado, o app roda sem trava em vez de nunca iniciar.

**Composição da base** (`graphics/renderer._build_base_canvas`):

| Camada | Origem |
|---|---|
| Fundo `solid` | Cor dominante (ColorThief, `quality=4`) |
| Fundo `mesh` | `mesh.py`: 3 ou 4 cores (dominante + paleta de acentos), manchas gaussianas mescladas em OKLab numa grade de 64 px, ampliada em float e arredondada com dither Bayer 8×8 |
| Fundo `blur` | A própria capa cobrindo a tela, desfocada numa cópia 1/4 (sigma = lado menor × `blur_strength` × 0,001), com vinheta radial |
| Halo | Sombra preta (`shadow_blur_radius`) ou glow na cor mais vívida da paleta, afastada da cor de fundo até contrastar |
| Moldura | `single` (1 borda, 5%) ou `double` (7,5% + 3,5%). A arte encolhe para o conjunto ocupar a caixa original |
| Arte | Redimensionada com LANCZOS e cantos arredondados (`corner_radius`) |

A paleta de acentos é uma segunda quantização do ColorThief (cerca de 200 ms) e só é calculada
com `mesh` ou `art_glow` ligados.

### 2.3 Android: módulos e componentes

| Módulo | Conteúdo | Dependência de Android |
|---|---|---|
| `:core` | Settings, `SyncEngine`, `decide`, backoff, `ApiThrottle`, `TrackAlbumIndex`, cliente da API (OkHttp), port do ColorThief, layout, mesh, blur, moldura, vidro, chave de cache, eviction, quadros por forma de tela (`ScreenFrames`), atualização do app (`update/`), letras (`lyrics/`: cliente LRCLIB, resposta em memória, pré-busca, LRC sincronizada, modelo do widget de letra e regras do balão de letra), layout do compartilhar letra e do compartilhar capa (`share/`, §2.9), tema fixado (`theme/`: modelo, arquivo, captura, widget, notificação, bloco) e posição da reprodução (`sync/PlaybackTimeline`, `PlaybackSlot`) | Nenhuma (JVM pura, testável sem aparelho) |
| `:app` | OAuth (AppAuth + Tink), render em Canvas, cache de bases, aplicação do wallpaper, serviços, telas, instalador de atualizações, imagem e tela de compartilhar letra e capa (`share/`, `ui/LyricsShareScreen.kt`, `ui/CoverShareScreen.kt`), tema fixado (`theme/`, `ui/PinnedThemeSection.kt`), widgets (`widget/`) e balão de letra (`bubble/`) | Sim |

DI manual: um `AppContainer` por processo (`WallpaperApp.kt`) com uma instância de cada
dependência longa: `SettingsRepository`, `SpotifyAuth`, `SpotifyApi`, `WallpaperComposer`,
`WallpaperUpdater`, `SyncEngine`, `SyncController`, `LiveWallpaperFrames`, `UpdateController`,
`LyricsPrefetch`, `LyricsShare`, `CoverShare` (§2.9), `AlbumArtStore` (um só, dividido entre o `WallpaperComposer`
e o tema: o lock é por instância), `PinnedThemeRepository`, `ThemeWidgets`, `PlaybackSlot`,
`SyncedLyricsCache` (um só, dividido entre o widget de letra e o balão), `LyricsWidgets` e
`LyricsBubbles` (§2.7).

**Quem roda o `SyncEngine`** (nunca os dois ao mesmo tempo: `run()` usa um `Mutex`):

| Dono | Quando | Comportamento |
|---|---|---|
| `SyncService` (FGS `specialUse`) | Modo padrão | Roda o engine **só com a tela ligada** (`screenOnFlow` + `collectLatest`). A volta da rede acorda um backoff. Alimenta o engine com o MediaSession se a opção estiver ligada |
| `SpotifyMediaListener` (NotificationListenerService) | Modo local (`useMediaSession` + `localOnly`) | Sem serviço em primeiro plano e sem notificação fixa. Sem nada tocando no aparelho, não faz nenhuma consulta |

Componentes de apoio:

- `SyncController`: o único ponto que liga e desliga o sync. Grava `syncEnabled` e escolhe
  entre o serviço e o listener.
- `SyncResumeReceiver`: `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` → `resumeIfEnabled()`.
- `SyncTileService`: bloco do sync nas Configurações rápidas.
- `ThemeTileService`: bloco do tema fixado nas Configurações rápidas (§2.7).
- Os dois donos do engine também publicam a posição da reprodução no `PlaybackSlot` (§2.7).

**`SyncEngine.pollOnce`** (`:core/sync/SyncEngine.kt`), equivalente ao Poller:

1. Na primeira vez, carrega o `lastRenderedTrackId` (`FileRenderMemory`) e restaura o índice.
2. Pausado → `Paused`.
3. `redraw()` pendente (mudança de visual ou do tamanho da tela) → redesenha o que está na tela, sem API.
4. MediaSession tocando e opção ligada → `fromLocalSession`, o caminho híbrido. Uma faixa
   desconhecida faz uma chamada. Se a API ainda descreve outra faixa, a tracklist é buscada na
   hora para tentar achar esta. Se não achar, `Unknown` → backoff curto limitado ao intervalo.
5. Modo local sem nada tocando → `Idle`, sem chamada.
6. Senão, consulta a API pelo `ApiThrottle` (espaçamento mínimo de 5 s) → `decide` → render.
7. Ao fim do ciclo, grava o índice se mudou (fora do caminho crítico do wallpaper).

Estados publicados (`SyncStatus`, um `StateFlow`): `Starting`, `Paused`, `Idle`, `Showing`,
`RenderFailed`, `Retrying`, `Failing`, `SignedOut`, `Blocked`. `SignedOut` e `Blocked` encerram
o loop, e o serviço mostra o motivo numa notificação.

**Render e aplicação:**

1. `WallpaperComposer` calcula `baseCacheKey` e consulta o `AlbumBaseCache`
   (`cacheDir/album_bases`). Se a base não existe, baixa a arte e desenha a base.
   `drawFinal` desenha o texto.
2. `WallpaperUpdater` mede a tela a cada chamada (rotação, outro display). Celular (< 600dp)
   ganha canvas em retrato; tablet e dobrável aberto, um quadrado do lado maior com o conteúdo
   no quadrado central, visível nas duas orientações (`canvasSpec`):
   - `smoothTransition` desligado → `WallpaperApplier` → `WallpaperManager.setBitmap`, na tela
     inicial e opcionalmente na de bloqueio;
   - ligado → publica o bitmap em `LiveWallpaperFrames`, que o `LiveWallpaperService` mostra
     com crossfade de 300 ms. Guarda um quadro por forma de tela (`ScreenFrames`, até 2, todos
     do mesmo conteúdo: faixa + settings visuais, `frameContent`). O serviço mostra o de
     proporção mais próxima da superfície, então fechar o dobrável troca na hora, sem esticar
     o desenho da outra tela. Conteúdo novo descarta os outros quadros. A tela de bloqueio
     continua estática. Enquanto o live wallpaper não é escolhido, a imagem também é aplicada
     como estática.
3. **Troca de tela (dobrável aberto/fechado, tamanho de exibição/zoom):** o `AppContainer` coleta
   `canvasSpecs().resizes()` (`DeviceScreen.kt`). Gatilhos: `ComponentCallbacks` na window
   context e, **só abaixo do Android 12**, um `DisplayListener` do display principal (antes
   do 12 a window context não recebe configuração; do 12 em diante o listener dispararia a
   cada troca de taxa de atualização). No Android 11 o `sw` sai dos bounds da janela, não
   dos resources, que ficam presos à tela da criação. `resizes()` (`CanvasResizes.kt`) compara
   `(canvasWidth, canvasHeight, density)`; se algum mudou, chama `SyncEngine.redraw()`:
   redesenha a faixa na tela sem chamada à API. A densidade conta porque o zoom muda a escala
   dp sem mudar os pixels, e o texto tem piso em dp (`WallpaperLayout`:
   `maxOf(short × fração, MIN_*_DP × density)`). Quando o piso não vence, o redesenho repete a
   mesma imagem (custo aceito). Rotação de celular não conta (canvas e densidade iguais). Com o sync parado, o redesenho fica pendente até
   ele voltar. Após a morte do processo, a faixa na tela é esquecida e só a próxima faixa
   redesenha.
4. `WallpaperBlockedException` (aparelho sem wallpaper ou política proibindo) para o sync.
   `TrackNotDrawableException` (álbum sem imagem) marca a faixa como impossível de desenhar,
   para não tentar de novo a cada consulta.

### 2.3b Desktop: exe do Windows (CI)

```
PR com código do desktop → windows.yml → test ∥ build (PyInstaller + smoke test), sem publicar
push em main (desktop)   → windows.yml → test ∥ build → publish → pré-release `desktop` (substituída a cada push)
```

`test` e `build` rodam em paralelo; `publish` precisa dos dois, então nunca sai um exe com
teste falhando. Os dois instalam com `uv` (§6).

`scripts/build-exe.ps1` gera o exe de um arquivo só (`--onefile --windowed`) e grava `build_info.txt` (`<sha> <data>`) dentro dele: sem git, a bandeja lê a versão dali (`app_version.current_version`). `scripts/smoke-exe.ps1` abre o exe com um perfil descartável e um `client_id` falso e lê o `app.log` a cada 0,5 s até o app abrir o login do Spotify
(`accounts.spotify.com/authorize`, o mais longe que um `client_id` falso chega); daí espera
mais 5 s de folga. O teto é 25 s para um app que nunca chega lá. Falha se ele morrer, se não
houver log ou se o log tiver `ModuleNotFoundError`, `ImportError` ou "SMTC watcher failed" (o `SmtcWatcher` engole o erro e só loga, então um módulo do `winsdk` faltando passaria batido). `scripts/smoke-helper.ps1` roda o `apply-lockscreen.exe` antes de ele ser empacotado: com `--windowed`, um import faltando seria uma caixa de erro a cada troca de faixa.

No exe (`sys.frozen`): Restart e autostart rodam o próprio exe, sem `main.py`; o Restart passa `PYINSTALLER_RESET_ENVIRONMENT=1` para o novo exe não usar a pasta temporária do antigo, que some quando o antigo sai; o item "Check for updates" não aparece (`updater=None`).

**Tela de bloqueio no exe:** a task roda elevada a cada troca de faixa, e um `--onefile` desempacota ~100 MB a cada execução. O build faz um segundo exe minúsculo, `apply-lockscreen.exe` (`scripts/apply_lockscreen.py`, só `winreg` e JSON), e o empacota dentro do app; `lockscreen._sync_helper` o copia para `%LOCALAPPDATA%\SpotifyWallpaperEngine\` e a task aponta para essa cópia, que não muda de lugar quando o usuário baixa um exe novo. A cada início, **só na instância que fica** (depois do mutex: uma cópia que sai logo, aberta de Downloads ou de um zip, não toma nada), `refresh_helper` atualiza a cópia se ela já existe, e `refresh_autostart` reaponta a chave `Run` para o exe em execução quando o autostart está ligado e o caminho mudou (um exe novo baixado em outra pasta). Não liga o autostart sozinho nem mexe no autostart da instalação com Python (`main.py`). Desligar a tela de bloqueio apaga a task e o helper.

### 2.4 Android: CI e atualização no app

```
push em main   → release.yml → APK release assinado → GitHub Release r<versionCode> (latest)
push em branch → debug.yml   → APK debug assinado   → pré-release debug-<slug> (substituído a cada push;
                                   pulado em push só de desktop/docs, §6)
                                   cada release leva o APK + update.json
app: seção "Atualizações" → UpdateClient (API do GitHub, sem token) → update.json
     → versionCode maior? → baixa → confere SHA-256 → ApkInstaller (sessão do PackageInstaller)
```

| Componente | Papel |
|---|---|
| `UpdateController` (`:core`) | Lógica da seção: uma ação por vez. Fases `Checking` → `Downloading` → `Installing`, ou `UpToDate`, `Older`, `NoBuild`, `WrongPackage`, `NeedsPermission`, `Failed`. `Installing` não trava o botão: o sistema pode nunca responder (confirmação bloqueada em segundo plano ou fechada com Home). A lista de branches é buscada uma vez por processo; só "Atualizar lista" busca de novo, então reabrir ou girar a tela não gasta chamada |
| `UpdateClient` (`:core`) | Release: `releases/latest`. Debug: lista as pré-releases `debug-*` (páginas de 100, até 5; cada página é uma chamada). Ao verificar, relê o release da branch pela tag (`releases/tags/{tag}`) antes do `update.json`, porque a CI substitui o release a cada push e o da lista em cache pode apontar para o APK do build anterior. Baixa para `cacheDir/updates` |
| `UpdateInfo` / `GithubReleases` (`:core`) | Parse e validação do `update.json` (SHA-256 com 64 hex, `versionCode` > 0, `apk` como nome de arquivo simples, porque vira caminho na pasta de download) e da resposta do GitHub |
| `ApkInstaller` (`:app`) | Abandona as sessões anteriores do app (e a cópia do APK delas), abre uma nova no `PackageInstaller`, grava o APK e faz o commit. Pede "instalar apps desconhecidos" |
| `InstallResultReceiver` (`:app`, não exportado) | Abre a confirmação do sistema e guarda o intent em `AppContainer.pendingInstallConfirmation`; a seção mostra "Confirmar instalação" para reabri-la (sessão expirada → erro na tela). Limpa o intent e devolve o resultado ao controller |

O canal é o do build instalado: o release só olha o release, e o debug escolhe uma branch.
Ele vem pré-selecionado com a própria branch (`BuildConfig.GIT_BRANCH`) enquanto ela tiver
build. Um `update.json` de outro pacote é recusado (`WrongPackage`).

### 2.5 Android: compartilhar letra

Só no Android (fora da regra de paridade). O botão "Compartilhar letra" fica no cartão de
status da tela principal. A notificação não tem esse botão.

**Quando o botão aparece (#18):** `shareTarget(status, onScreen)` (`:core`,
`lyrics/ShareTarget.kt`) devolve a faixa a que o botão se refere, ou `null` (sem botão).
`MainScreen` usa esse valor para mostrar o botão e para abrir a tela.

| Status | Faixa do botão |
|---|---|
| `Showing` | A que está tocando |
| `Idle` (música pausada) | A que o wallpaper ainda mostra: `SyncEngine.onScreen` |
| `Starting`, sync pausado, falha de desenho, deslogado, bloqueado | Nenhuma: o wallpaper não está sendo mantido |
| `Retrying`, `Failing` | Nenhuma: o wallpaper existe, mas o botão some durante o problema de rede, como antes |

`shareTarget` devolve `null` para todo status que não seja `Showing` ou `Idle`.
`SyncEngine.onScreen` é a última faixa em `Showing` (inclusive quando a faixa já estava no
wallpaper), só em memória. Nada novo vai para o disco.

```
tela principal visível ─► LyricsPrefetch.follow ─► LyricsSlot (1 resposta, em memória)
                                                      │  LrclibClient (lrclib.net/api)
botão ─► LyricsShareScreen ─► ShareScreenModel ─► LyricsPrefetch.watch(faixa)
             escolha de versos ─► ShareLayout (:core) ─► ShareRenderer ─► prévia
             "Compartilhar"   ─► ShareFiles (1 JPEG em cache/share) ─► FileProvider ─► share sheet
```

| Componente | Papel |
|---|---|
| `LrclibClient` (`:core`) | `/get` quando álbum **e** duração são conhecidos; senão (ou sem resultado) `/search` ranqueado como o spotifast. Pede pelo **primeiro artista** da lista da API Web; no modo local (MediaSession) só existe o texto já juntado. 404/400 = sem letra; outras falhas = "sem rede". Não passa pelo `ApiThrottle` (429 e backoff são do Spotify). `callTimeout` de 20 s |
| Ranking do `/search` | Título precisa bater (comparação solta). Artista certo +1000. Duração com diferença > 30 s descarta; senão +(30 − diferença) × 10. Sincronizada +200, só texto +50. Empate: vence a primeira |
| `LyricsSlot` (`:core`) | Uma resposta em memória, "não encontrada" incluída. Descartada na troca de faixa. Nada vai para o disco |
| `LyricsPrefetch` (`:core`) | `follow`: roda em `repeatOnLifecycle(STARTED)` na `MainScreen`, busca ao abrir e a cada troca de faixa. O serviço de sync **nunca** pede letra. `watch(faixa)`: a tela de compartilhar pede a da própria faixa, sem custo se já está guardada ou em andamento |
| `ShareLayout`, `VerseSelection` (`:core`) | Geometria da imagem e escolha dos versos |
| `WallpaperComposer.obtainBase` | Entrega a base do wallpaper **do cache** (normalmente sem download). Depois de mudar zoom ou estilo, desenha e guarda a base igual ao wallpaper |
| `ShareRenderer` (`:app`) | Cartão de vidro exatamente sobre a arte desenhada (sem a moldura), miniatura recortada da base, cabeçalho, versos e o texto inferior do próprio wallpaper |
| `ShareFiles` (`:app`) | No máximo um arquivo por tipo (letra `letra-`, capa `capa-`, §2.9), JPEG q95. Apagado quando o próximo do mesmo tipo é gravado e quando o app abre. Nunca usa o cache de álbuns |
| `LyricsShareViewModel` / `ShareScreenModel` (`:app`) | Estado no escopo da activity: rotação, dobra e zoom mantêm letra, seleção e imagem. No modo paisagem, as partes ficam lado a lado |

**Enquadramento da imagem:** recorte 9:16 centrado no bloco arte → texto
(`art_offset_y_pct` nunca corta o cartão). Uma tela já 9:16 não é recortada. Canvas
quadrado (tablet, dobrável aberto) gera imagem quadrada. O texto do cartão escala com o
cartão, não com a densidade; os pisos são frações da largura da imagem.

**Isolamento:** compartilhar nunca toca no sync, no `ScreenFrames`, no `frameContent` nem no
`baseCacheKey`. Os campos novos de `NowPlaying` ficam fora do `frameContent`, e o
`BASE_RENDER_VERSION` não mudou.

**Medido no A71 (release):** base do cache 75–119 ms (sem cache, desenhada: ~1,3 s);
desenho 41–51 ms com a base já pronta; JPEG de 161–198 KB em 31–42 ms; do botão à primeira
prévia ~370–540 ms com a letra já buscada (inclui um debounce de 250 ms).

### 2.6 Desktop: widget de letra sincronizada

Widget do desktop, no Windows e no Linux; o Android tem o seu (§2.7, decisão de 2026-12-27).
É uma janela sem borda e sem botão na barra de tarefas, com a letra da faixa tocando: a linha atual fica destacada
e a coluna rola até ela em 350 ms. Fica **desligado por padrão** e é ligado na janela de
configurações (*Lyrics widget › Show*, §2.2).

```
smtc-watcher / mpris-watcher ── get_snapshot() + get_timeline() ──┐
                                                  ┌───────────────┘
                                                  ▼   QTimer 100 ms (só com o widget ligado)
Qt (principal): QtHost._tick ─► LyricsWidgetController.tick ─► View ─► LyricsWindow
                                    │ FetchRequest                        ▲ set_background
                                    ▼                                     │
               thread "lyrics" ─► LyricsSlot ─► LrclibClient ─► lyrics_ready / lyrics_failed (sinais)
poller: render ─► TintHolder.set(cor do álbum) ──────────────────────────┘
janela de configurações: Show / Lock / On top / Reset ─► QtHost (thread do Qt)
```

| Componente | Papel |
|---|---|
| `QtHost` (`lyrics_widget/qt_host.py`) | Dono do `QApplication`. Só a thread do Qt toca em widgets: a bandeja e a busca falam com ela por sinais do `_Bridge` (conexão enfileirada). Implementa `LyricsWidgetControls`, o protocolo que a janela de configurações usa (§2.2); `open_settings()` cria e mostra a janela. Grava as settings do widget pela thread do Qt |
| `LyricsWindow` | Fundo translúcido arredondado (alfa 200). A fonte cresce com a largura (13–34 px). Destravado, arrastar move a janela e arrastar a 8 px da borda redimensiona; a posição é gravada 600 ms depois de soltar |
| `LyricsWidgetController` (`lyrics_widget/controller.py`) | Puro (sem Qt, sem rede). A cada tick recebe o snapshot e a timeline e devolve um `View` e, se preciso, um `FetchRequest`. Espera até 2 s pela duração da faixa antes de buscar (ela permite o `/get` exato). Falha de rede → tenta de novo a cada 30 s na mesma faixa. Resposta de outra faixa é descartada |
| `SongClock` (`lyrics/song_clock.py`) | Posição atual a partir da última `TimelineSample`, extrapolada pelo `time.monotonic()` × `rate` enquanto toca e congelada com a música pausada. Cada amostra substitui a anterior. Um seek corrige na hora: o Spotify o avisa pelo SMTC na mesma hora (`timeline_properties_changed`), sem esperar a atualização periódica (verificado pelo usuário em 2026-09-29) |
| `TimelineSample` (`os_integration/smtc.py`) | Posição do SMTC levada ao instante da leitura (`position + idade × rate`) e presa ao relógio monotônico. Um carimbo com mais de 12 h (DateTime não preenchido = ano 1601) ou do futuro não soma nada. O MPRIS não tem carimbo (`stamp=None`): a posição é lida na hora (§2.8) |
| `LyricsSlot` (`lyrics/slot.py`) | Port do `LyricsSlot` do Android. Uma resposta em memória, com "não encontrada" e "instrumental" incluídas, descartada na troca de faixa. Uma busca por vez; um pedido da mesma faixa espera a busca em andamento |
| `LrclibClient` (`lyrics/lrclib.py`) | Port do cliente do Android (§2.5): `/get` com álbum e duração, senão `/search` com o mesmo ranking. Letra sincronizada (LRC `[mm:ss.xx]`) primeiro; sem ela, texto simples. **Diferente do Android:** se o `/get` acha só texto simples, roda também o `/search`, e uma versão sincronizada da mesma gravação (mesmo ranking, diferença ≤ 30 s) vence. Se nada sincronizado serve, ou se o `/search` falha na rede, fica o texto do `/get`. `/get` sincronizado ou instrumental encerra na hora, sem busca. Timeout de 10 s para conectar e 10 s para ler. Fora do `ApiThrottle` do Spotify |
| `widget_background` (`lyrics_widget/colors.py`) | Cor do álbum (`TintHolder`, vinda do render, §2.2) escurecida em passos de 5% até o texto branco ter contraste de 4,5:1. Sem cor ainda: `(18, 18, 18)` |
| `geometry.py`, `window_layer.py`, `fullscreen.py` | Posição padrão (canto inferior direito da área útil do monitor principal, 24 px das bordas, 420×190), restauração da posição salva, camada da janela (`SetWindowPos`) e detecção de tela cheia (`SHQueryUserNotificationState`). Os dois últimos só no Windows |
| `HyprlandWidgetWindow` (`lyrics_widget/hyprland_window.py`) | Só Linux, com Hyprland: posição, camada e tela cheia por regra de janela e `hyprctl` (§2.8) |

**Estados (`Phase`):**

| Estado | Quando | Janela |
|---|---|---|
| `HIDDEN` | Nada tocando (sem snapshot ou sem título) | Escondida |
| `LOADING` | Faixa nova, busca pendente | "Looking for lyrics…" |
| `SYNCED` | Letra com tempos | Linha atual destacada (alfa 255, as outras 110), rolagem animada; antes da primeira linha, ela espera na âncora (40% da altura) |
| `TEXT` | Só texto (o LRCLIB não tem versão sincronizada; comum em música brasileira) | Rola junto com a faixa (posição ÷ duração), com um selo "Not synced" no canto superior direito (`View.badge`) |
| `NO_LYRICS` / `INSTRUMENTAL` | LRCLIB não tem / marcada como instrumental | Mensagem |
| `UNAVAILABLE` | LRCLIB inacessível | Mensagem; nova tentativa em 30 s |
| `NO_SOURCE` | `use_smtc` desligado | "Turn on use_smtc to follow the song" |

Com a música pausada, a posição congela e a letra fica parada na linha atual.

**Camada e travamento** (no Linux, ver §2.8):

- Padrão (Windows): **atrás das janelas** (`WindowStaysOnBottomHint` + `SetWindowPos(HWND_BOTTOM)`).
  Some com Win+D, como os ícones da área de trabalho.
- *Always on top* (Windows): acima de tudo (`HWND_TOPMOST`). Nesse modo, a janela se esconde enquanto
  um app em tela cheia, um jogo ou uma apresentação ocupa a tela (verificado uma vez por
  segundo).
- *Lock position*: `WindowTransparentForInput`, os cliques passam pela janela.
- A posição é gravada **por monitor** (`screen_key` = nome + dados do EDID). Ela é descartada,
  e a janela volta ao canto padrão, se o monitor sumir ou se menos da metade dela ficar
  dentro dele. Quando é mantida, é puxada para dentro do monitor.

**Invariantes:**

- A letra nunca vai para o disco, o log, fixtures ou commits. O log registra só o tipo do
  resultado (`SyncedLyrics`, `NotFound`...).
- Buscas só acontecem com o widget ligado: desligado, o timer para e não há tick.
- O LRCLIB fica fora do `ApiThrottle` do Spotify. Nenhuma chamada nova à API Web do Spotify.
- O Poller, `base_cache_key` e o desenho do wallpaper não mudaram.

### 2.7 Android: tema fixado e widgets

Só no Android (fora da regra de paridade, decisões do usuário em 2026-12-27 e, para o balão
de letra, em 2026-12-30). Nada disso toca no `SyncEngine`, em `baseCacheKey`, em
`frameContent` nem no `BASE_RENDER_VERSION`, e nada disso chama a API Web.

**Tema fixado:** o visual de uma música, congelado. Só muda quando o usuário fixa outra
música ou limpa; nunca com a música que toca.

```
faixa do wallpaper (shareTarget) ─► PinnedThemeRepository.pin
   └─ PinnedThemeCapture: capa do AlbumArtStore ─(ausente ou danificada)─► CDN do Spotify
        └─ WallpaperRenderer.themeColorsOf (mesmo ColorThief e fallback do wallpaper)
             └─ PinnedThemeStore (files/pinned_theme) ─► theme: StateFlow<PinnedTheme?>
                  ├─ ThemeWidgets                         (widget do tema)
                  ├─ SyncService / SyncNotifications      (cor da notificação)
                  ├─ ThemeTileService                     (bloco)
                  ├─ LyricsWidgets                        (cor do widget de letra)
                  └─ LyricsBubbles                        (cor do balão de letra)
```

| Componente | Papel |
|---|---|
| `PinnedTheme` (`:core`) | Álbum, faixa, artista, URL da capa, dominante, acentos, `pinnedAtMs` e os bytes da capa oficial. `trackId` só guarda id do Spotify: a chave local `artista::título` vira `null`. `canPinTheme` exige álbum e URL da capa |
| `PinnedThemeCapture` (`:core`) | Usa a capa do `AlbumArtStore`. Se ela sumiu ou não decodifica, baixa de novo do CDN (mesmo `ArtSource` do wallpaper) e guarda. Nunca usa a miniatura do MediaSession e nunca chama a API Web. As cores vêm do mesmo passe do wallpaper, reaproveitando as `AlbumColors` guardadas |
| `PinnedThemeStore` (`:core`) | `theme.json` (versão 1) e `art.bin`. Cada arquivo é gravado ao lado e renomeado, a capa primeiro. O JSON leva o SHA-256 da capa: arquivo ausente, danificado, de outra versão ou com hash divergente = "sem tema". `clear()` apaga o `theme.json` primeiro e devolve `false` se algum arquivo ficou |
| `PinnedThemeRepository` (`:app`) | Um por processo. Lê o disco uma vez no início; uma mudança por vez (`Mutex`); grava antes de publicar. Resultados: `Pinned`, `NotPinnable`, `Offline` (CDN falhou), `NotSaved`, `Failed` (erro inesperado: registra e relê o disco, nunca derruba o processo). `clear()` devolve `false` quando o arquivo não pôde ser apagado; aí o tema publicado é o que ficou no disco |
| `PinnedThemeSection` (`:app`) | Seção "Tema fixado" na tela principal: prévia (capa, faixa, artista, amostras de cor), "Usar esta música como tema" (só com `canPinTheme` da faixa do botão de compartilhar), "Limpar tema", fundo do widget e cor da notificação. Se limpar falha, mostra "Não foi possível remover o tema" e o tema continua |
| `ThemeTileService` (`:app`) | Bloco "Tema fixado". Ativo com tema; inativo se a faixa do wallpaper pode ser fixada; indisponível sem nada. O toque alterna: limpa o tema ou fixa a faixa do wallpaper, nunca troca um tema por outro. Com o celular bloqueado, pede o desbloqueio antes. Com o status ainda `Starting`, abre o app |

A faixa que pode ser fixada é a do botão de compartilhar (`shareTarget`, §2.5): `Showing`
ou `Idle` com `onScreen`.

O tema não muda as cores do sistema (Material You): o live wallpaper não informa
`WallpaperColors` próprias (§4).

**Cor da notificação do sync (`notification_tint`):** `off` (padrão, notificação como antes),
`color` (`setColor` com a dominante) ou `colorized` (`setColorized`, permitido para serviço em
primeiro plano). Sem tema, sempre sem cor. O `SyncService` redesenha a mesma notificação
quando muda o status, o tema ou a opção. O modo local não tem notificação: a seção avisa.

**Widget do tema (`ThemeWidgets`, `widget_theme.xml`):** `RemoteViews` com a capa (no máximo
300 px no lado maior, cantos arredondados nos pixels porque `RemoteViews` não recorta antes
do Android 12), faixa e artista. Fundo `solid` (dominante) ou `gradient` (dominante → primeiro
acento), pela chave `theme_widget_background`; cor do texto por `textColorFor`, como no
wallpaper. Sem tema, mostra o convite para fixar. `updatePeriodMillis = 0`: redesenha só quando
o tema ou a opção mudam, ou quando o launcher pede (`ThemeWidgetProvider`, com `goAsync`).
Toque → `WidgetTapActivity` (invisível), que tenta nesta ordem a faixa no Spotify
(`spotify:track:<id>`, só id base62), o Spotify e o app. Sem id do Spotify (tema fixado no
modo local, `trackId` nulo), começa pelo Spotify. O `PendingIntent` leva nos extras se havia
tema e o `trackId` do desenho: um toque que inicia o processo acerta o destino antes de o tema
ser lido do disco. Sem os extras, a activity usa o tema em memória.

**Widget de letra sincronizada (`LyricsWidgets`, `widget_lyrics.xml`):** a linha cantada e a
próxima, da faixa do wallpaper (`SyncEngine.onScreen`), sobre a dominante do tema (sem tema,
fundo neutro). Toque abre o app. Quando o launcher pede (`LyricsWidgetProvider`), o
`goAsync` mantém o processo vivo até o `follow` desenhar ou decidir que não há o que desenhar,
no máximo 5 s; não espera a busca da letra.

```
SyncService / SpotifyMediaListener ─► MediaSessionProbe (posição, velocidade, elapsedRealtime)
     └─ PlaybackSlot.publish(dono, PlaybackTimeline) ─► AppContainer.playback
LyricsWidgets.follow: tela ligada + widget na tela + sync ligado + acesso a notificações
     ├─ sameTrack(onScreen, timeline)  (título + primeiro artista)
     ├─ SyncedLyricsCache.load ─► LrclibClient.syncedLyrics ─► parseLrc
     └─ lyricsWidgetFrame ─► currentLine ─► RemoteViews; agenda o próximo desenho
```

| Componente | Papel |
|---|---|
| `parseLrc`, `currentLine` (`:core`, `TimedLyrics.kt`) | Porte de `parse_lrc` e `current_line` do desktop. Vários carimbos por linha, tags sem tempo ignoradas, fração lida até o ms, linhas do mesmo instante na ordem do arquivo. Diferença: um carimbo grande demais para `Long` encerra os carimbos daquela linha em vez de falhar o arquivo |
| `LrclibClient.syncedLyrics` (`:core`) | Como o widget do desktop: `/get` exato; se ele só tem texto, `/search` só entre os sincronizados (falha nesse `/search` = sem tempos); sem `/get`, o `/search` ranqueado. `null` = sem letra sincronizada. `lyrics()` e o compartilhar não mudam |
| `PlaybackTimeline` (`:core`) | Porte do `TimelineSample`: posição no `elapsedRealtime`, extrapolada pela velocidade enquanto toca, parada em pausa, presa entre 0 e a duração. Leva a `trackKey` da sessão |
| `PlaybackSlot` (`:core`) | Última timeline. Só os dois donos do engine escrevem (sem terceiro coletor do MediaSession). Cada dono só limpa a timeline que ele mesmo publicou |
| `sameTrack` (`:core`, `TrackMatch.kt`) | A faixa do wallpaper (nomes da API Web) e a da sessão são a mesma se o título bate (depois de `cleanTitle` e `normalize`) e o artista é igual ou o primeiro artista bate. A sessão escreve colaborações de outro jeito ("A, B", "A & B", "A feat. B") |
| `SyncedLyricsCache` (`:core`) | Uma instância no `AppContainer`, dividida entre o widget e o balão: uma busca por faixa para os dois. Uma busca por faixa, as 32 mais recentes em memória (achou ou não). A busca roda no `appScope` como um `Deferred` por faixa: se o widget recomeça no meio (seek, rajada de atualizações da sessão), ela continua, e o próximo pedido da mesma faixa espera a mesma busca. Uma falha (qualquer exceção) fica marcada só para aquela faixa, até outra faixa ou até a tela ligar de novo |
| `lyricsWidgetFrame` (`:core`) | Estados `Empty`, `NoAccess`, `Loading`, `NoSyncedLyrics`, `Unavailable`, `Lines`. Tocando, o próximo desenho é no início da próxima linha (pela velocidade, mínimo 100 ms). Com a duração conhecida, uma linha no fim da faixa ou depois dele (linha vazia final, letra de outra versão mais longa) não é agendada, nem nada depois que a posição chega ao fim. Pausado, nada é agendado |

Regras do widget de letra:

- Sem timer fixo (`updatePeriodMillis = 0`). Tela desligada ou nenhum widget na tela inicial →
  nada é buscado nem desenhado. Sync desligado → widget vazio, sem busca. Música pausada → a
  linha fica e nada é agendado.
- Busca só para a faixa cuja posição é conhecida (a que toca neste aparelho), com acesso a
  notificações e "Reagir na hora" ligado. Sem isso, `NoAccess`. Reprodução em outro aparelho
  não tem posição: `Empty`.
- As buscas são do widget e do balão, fora do `SyncEngine` e do `ApiThrottle`, com um cache
  só para os dois. O `LrclibClient` é o mesmo do compartilhar, mas o cache do compartilhar é
  outro: a mesma faixa pode ser pedida pelo compartilhar e pelo widget/balão.
- A letra fica só em memória.

**Balão de letra (`LyricsBubbles`, `bubble/`, chave `lyrics_bubble`):** uma janela pequena
por cima de qualquer app com a linha que está sendo cantada, da faixa do wallpaper, nas
cores do tema fixado (sem tema, fundo neutro `#303030`; texto por `textColorFor`). Par do
widget Qt do desktop no Android; o desktop não tem porte. Vive no `AppContainer`, não no
`SyncService` (parado no modo local) nem no `SyncController`: só reage a `sync_enabled`.

```
unlockedFlow + canDrawOverlays + hiddenFor ─┐
settings (só as chaves do balão) + tema    ─┼─► LyricsBubbles.follow (collectLatest)
SyncEngine.onScreen + PlaybackSlot         ─┘     ├─ lyricsBubbleAllowed / bubbleHiddenFor (gates)
                                                  ├─ SyncedLyricsCache.load (o mesmo do widget)
                                                  ├─ lyricsWidgetFrame ─► lyricsBubbleLine
                                                  └─ LyricsBubble (WindowManager) + notificação
```

| Componente | Papel |
|---|---|
| `LyricsBubbleModel.kt` (`:core`) | Regras puras: `lyricsBubbleAllowed` (ligado, sync ligado, permissão de sobreposição, tela ligada e desbloqueada, app fora da tela), `bubbleHiddenFor` (oculto até a próxima faixa), `lyricsBubbleLine` (só a linha atual e só tocando), `bubbleHideDelayMs` (`HIDE_GRACE_MS` = 1 s), tamanhos (`LyricsBubbleSize`), `snapBubble`/`placeBubble` (lado + fração da altura) e `overCloseTarget` |
| `LyricsBubbles` (`:app`) | Segue as entradas pelo tempo de vida do processo. Desenha só a linha atual e agenda o próximo desenho pelo `nextUpdateInMs` do quadro, como o widget. Expõe `shown` para a notificação do sync |
| `LyricsBubble` (`:app`) | Views simples via `WindowManager` (`TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE`), sem serviço em primeiro plano próprio. Arrastar encosta no lado mais próximo; tocar abre o app; soltar no ✕ (alvo embaixo, aparece durante o arraste) esconde. A largura acompanha a linha até o limite do tamanho; é recolocado depois de rotação. `show()` com linha, tamanho e cores iguais ao último não faz nada. Um `addView` recusado esconde o balão em vez de derrubar o processo |
| `LyricsBubbleNotification` (`:app`) | Ação "Ocultar balão" (`LyricsBubbleHideReceiver`). No modo local, sem a notificação do sync, posta a própria enquanto o balão está na tela: silenciosa, importância mínima, canal `lyrics_bubble` |
| `unlockedFlow` (`:app`, `ScreenState.kt`) | Tela ligada e sem keyguard. Confia no `ACTION_USER_PRESENT`: na One UI o `isKeyguardLocked` ainda é `true` quando ele chega |

Regras do balão:

- Aparece só com música tocando, celular desbloqueado, sync ligado, a opção ligada e a
  permissão "Sobrepor a outros apps" (`SYSTEM_ALERT_WINDOW`) concedida. O interruptor na tela
  principal abre a página do sistema quando ela falta. A permissão é relida no `onResume` da
  `MainActivity` e ao desbloquear.
- Os gates (bloqueado, sem permissão, sync desligado, oculto pelo usuário) escondem na hora.
  Sem linha para mostrar (pausa, sem letra, quadro que não é de linhas), um balão na tela
  espera `HIDE_GRACE_MS` (1 s) antes de sair: seek, troca de faixa e buffering passam por
  `PAUSED`/`BUFFERING` por um instante, e a próxima emissão cancela a espera.
- Oculto pelo ✕ ou por "Ocultar balão", fica oculto até a próxima faixa. A ação aparece na
  notificação do sync enquanto o balão está na tela; no modo local, na notificação própria.
- Busca de letra só com o balão permitido e a música tocando; pausado, nenhuma busca. Mesmas
  condições de faixa do widget (`sameTrack`, acesso a notificações, "Reagir na hora").
- Posição gravada em `Settings` ao soltar (`lyrics_bubble_side`, `lyrics_bubble_y`, §3.3),
  como o `lyrics_widget_geometry` do desktop. Lida ao aparecer; na tela, fica onde o dedo
  deixou.

### 2.8 Desktop: Linux (Omarchy/Hyprland)

O mesmo `main.py` roda no Linux (#21–#31). É o app em uso no Omarchy do usuário desde
2026-12-21 (autostart, a partir da `main`). Só o **Omarchy** (Hyprland + o shell
Quickshell do Omarchy) é suportado: o wallpaper, a tela bloqueada e a posição do widget
dependem de comandos e caminhos dele (§5.2). A escolha das peças está em §2.2.

| Peça | Windows | Linux |
|---|---|---|
| Fonte local | `SmtcWatcher` (winsdk) | `MprisWatcher` (`mpris.py`, D-Bus pelo `jeepney`) |
| Wallpaper | `SystemParametersInfoW` / `IActiveDesktop` | `omarchy_wallpaper.py`: link do Omarchy + `omarchy-shell` |
| Arquivo final | `wallpaper_{a,b}.png`, alternando | `wallpaper_<ns>.png`, um novo por troca |
| Resolução | `GetSystemMetrics`, DPI-aware | `hyprland.py`: `hyprctl monitors -j` |
| Tela bloqueada | Nome da área de trabalho de entrada | `omarchy-hyprland-session-locked`; sem Omarchy, `hyprlock` vivo e depois o `LockedHint` do logind |
| Tela de bloqueio | Scheduled Task elevada | No-op: segue o mesmo link |
| Autostart | `HKCU\...\Run` | `~/.config/autostart/SpotifyWallpaperEngine.desktop` |
| Instância única | Mutex `Local\` | `flock` (§2.2) |
| Ícone da bandeja | pystray | `QtTrayIcon` (`qt_tray.py`) |
| Posição do widget | Qt + `SetWindowPos` | Regra de janela por `hyprctl eval` (`hyprland_window.py`) |
| Token | Credential Manager | Secret Service, pelo mesmo `keyring` |
| Pastas | `%APPDATA%`, `%LOCALAPPDATA%` | XDG (§3.1) |

**Fonte local (`MprisWatcher`):** thread `mpris-watcher` com uma conexão bloqueante do
`jeepney` (Python puro, sem GLib), usada só por ela.

- Aceita os players `org.mpris.MediaPlayer2.*` cujo nome contém `spotify` ou `spotifast`,
  como o SMTC.
- Lê `PlaybackStatus`, `Metadata`, `Position` e `Rate` de cada player. `xesam:artist` é uma
  lista, juntada com ", ". Tempos MPRIS são microssegundos.
- Acorda com `PropertiesChanged`, `Seeked` (só o cliente oficial manda) ou
  `NameOwnerChanged`, e lê tudo pelo menos a cada 1 s; no máximo uma leitura a cada 0,25 s.
- Com dois players do Spotify abertos, segue o que toca; entre vários tocando, ou nenhum, o
  que mudou por último (`PlayerPicker`).
- Uma leitura que falha mantém o último snapshot; falhando por mais de 5 s, o snapshot é
  descartado. Sem barramento de sessão, o watcher loga e o app fica só com a API Web.
- Timeline (`next_timeline`): a amostra só é trocada quando muda faixa, estado, velocidade
  ou duração, quando a leitura está à frente da extrapolação ou quando a diferença passa de
  1,5 s (seek). O `Position` do spotifast anda em degraus de ~1,17 s (medido em 2026-10-01,
  comentário do código), e um degrau atrás não é seek.

**Wallpaper (`omarchy_wallpaper.set_wallpaper`):**

1. Exige a pasta do link (`~/.local/state/omarchy/current/`, montada a partir de `$HOME`,
   como o Omarchy faz) e o arquivo. Sem a pasta, levanta `WallpaperUnavailable` (um
   `OSError`; o poller não esquece a faixa, §2.1). Sem o arquivo, levanta `OSError` e o
   render falha.
2. Troca o link `~/.local/state/omarchy/current/background` por um link novo renomeado por
   cima (`os.replace`): nunca há um momento sem fundo.
3. Avisa o shell: `omarchy-shell background setInstant <arquivo>`, ou `set` com
   `smooth_transition` (a animação do próprio shell). Timeout de 5 s. Se o shell não
   responde ou recusa, só loga: o link já vale para a tela de bloqueio e para o próximo
   início do shell.
4. Apaga os `wallpaper_*.png` antigos da pasta, menos os fixados (`pinned_paths`): o atual,
   o que o link aponta (mesmo que outro programa o tenha posto) e os trocados há menos de
   2 s, que o shell ainda pode estar mostrando no fade.

**Wallpaper no Hyprland sem Omarchy (`hyprland_wallpaper.py`):** um arquivo novo por troca na
mesma pasta do Omarchy; ficam o atual, o anterior e o que o link do Omarchy aponta, se houver
(`pinned_paths`). Falha da ferramenta levanta `WallpaperUnavailable` (§2.1); arquivo ausente,
`OSError`.

| Backend | Disponível quando | Troca |
|---|---|---|
| `awww` (ou `swww`, o nome antigo) | `WAYLAND_DISPLAY` e o binário no PATH (`awww` antes de `swww`) | `awww img <arquivo> --transition-type none`, ou `fade` com 0,4 s quando `smooth_transition`. Sem resposta, sobe `awww-daemon` (sessão própria: sobrevive ao app), espera até 2 s pelo `query` e tenta de novo. Sobe uma vez só; de novo, só depois de uma troca que funcionou (o daemon morreu depois) |
| `hyprpaper` | `HYPRLAND_INSTANCE_SIGNATURE`, `hyprpaper` e `hyprctl` | `hyprctl hyprpaper preload`, `wallpaper "<monitor>,<arquivo>"` em cada monitor ativo (sem desativados e espelhos) e `unload unused`. O 0.8 não tem mais `preload`: a falha dele é ignorada. Sem resposta, sobe o `hyprpaper` e tenta de novo; de novo, só depois de uma troca que funcionou. Sem fade |
| `swaybg` | `WAYLAND_DISPLAY` e `swaybg` | Um `swaybg -i <arquivo> -m fill` novo por troca; 0,3 s depois, se ele está vivo, o anterior recebe SIGTERM. O pid fica em `swaybg.pid` no `state_dir()`, então o `swaybg` deixado por uma execução anterior também para; só se `/proc/<pid>/cmdline` ainda for `swaybg`. Sem fade |
| `command` (`wallpaper_command`) | O campo preenchido | `shlex.split` do texto, sem shell; cada `{path}` vira o arquivo (sem `{path}`, ele vai no fim). Saída diferente de 0, erro ao rodar ou timeout de 10 s levantam `WallpaperUnavailable`. Serve para qualquer outro setup (GNOME, KDE, Sway, X11). Sem fade. O Save da janela recusa, com o motivo numa caixa, um texto que o `shlex` não separa ou cujo programa não está no PATH (`HyprlandIntegration.command_error`) |

Os arquivos ficam em `~/.local/state/SpotifyWallpaperEngine/wallpaper/`, não no cache: o
link precisa apontar para um arquivo depois de um reboot, mesmo que algo limpe o `~/.cache`.
Um nome novo por troca porque o shell mostra o fundo numa `Image` do QML com cache por
caminho: com a/b, voltava a capa de duas faixas atrás (medido em 2026-10-01).

**Resolução (`hyprland.py`):** o Hyprland não tem monitor primário. Vale o habilitado de
menor `id`, sem contar os espelhados: o tamanho do canvas entra na chave da base, então não
pode seguir o foco. Tamanho em pixels físicos (sem dividir pela escala), com largura e
altura trocadas nos `transform` 1, 3, 5 e 7 (monitor girado).

**Tela bloqueada (`session_lock.is_omarchy_session_locked`):** roda
`omarchy-hyprland-session-locked` (timeout de 2 s). Saída 0 = bloqueada; 1 = desbloqueada;
2 = não sabe (por exemplo, sem `HYPRLAND_INSTANCE_SIGNATURE`). Qualquer coisa diferente de
0, inclusive falha ao rodar, conta como **desbloqueada**, com um aviso no log uma vez até a
checagem voltar a funcionar (§5.2). O Poller só consulta isso sem snapshot da fonte local
(§2.2).

**Tela bloqueada sem Omarchy (`session_lock.is_linux_session_locked`):** sem
`omarchy-hyprland-session-locked` no PATH (visto uma vez por execução), a sessão conta como
bloqueada se houver um processo `hyprlock` do próprio usuário (lido de `/proc/*/comm`, sem
subprocesso) ou se o `LockedHint` da sessão no logind for verdadeiro. O `LockedHint` vem do
barramento do sistema (jeepney): primeiro `/org/freedesktop/login1/session/auto`; fora de uma
sessão (app como serviço do usuário), a sessão `Display` de `/org/freedesktop/login1/user/self`.
A conexão e a sessão achada ficam guardadas e são refeitas depois de um erro. Nenhum dos dois
legível conta como **desbloqueada**, com um aviso no log uma vez até voltar a funcionar (decisão
1 do plano do Linux). Lido nesta máquina (Omarchy, desbloqueada): `hyprlock` ausente e
`LockedHint` falso pelos dois caminhos.

**Tela de bloqueio:** `lockscreen.follows_the_wallpaper()` é verdadeiro fora do Windows. Toda
função do módulo vira no-op (instalar, conferir e desinstalar devolvem sucesso; nunca há
task). O assistente não mostra a opção, e ele e a janela de configurações mostram só um aviso,
que depende de `lockscreen.omarchy_shows_the_wallpaper(settings)`: verdadeiro só com a pasta do
link do Omarchy, `wallpaper_backend` em `auto` ou `omarchy` e `wallpaper_command` vazio (a mesma
escolha de `linux_backends`). Então o aviso diz que a tela de bloqueio do Omarchy já mostra o
wallpaper. Senão (outro backend, mesmo no Omarchy, cujo link só o backend do Omarchy move), diz
que a tela de bloqueio continua com o fundo dela e aponta o `path` do background no
`hyprlock.conf`.

**Autostart (`autostart.py`):** `--install-autostart` (ou o assistente, "Iniciar com a
sessão") grava `$XDG_CONFIG_HOME/autostart/SpotifyWallpaperEngine.desktop` (ao lado e
renomeado). `Exec` = o Python do clone (`.venv/bin/python`, ou o que roda o app) + `main.py`,
com aspas e escapes do Desktop Entry. O uwsm do Omarchy roda essas entradas como units do
systemd. Um caminho com `%`, `$`, `'`, `"`, `` ` `` ou `\` é recusado com erro: o gerador do systemd não consegue
rodá-lo (verificado em 2026-10-01).

**Integração com o Hyprland (`hyprland_config.py`, grupo "Hyprland" nas Configurações):** fora
do Omarchy, o Hyprland não roda o autostart XDG sozinho nem sobe o daemon do wallpaper. O app
escreve um arquivo só dele, sobrescrito por ele, que roda no login o daemon do backend
(`awww-daemon`/`swww-daemon` ou `hyprpaper`; nada para o `swaybg`, que o próprio app sobe) e
depois o app (o mesmo comando do autostart, com aspas de shell):

| Config do usuário | Arquivo do app | Linha acrescentada |
|---|---|---|
| `~/.config/hypr/hyprland.lua` (Hyprland 0.56+; vence se os dois existem) | `wallpaper-changer.lua`: `hl.on("hyprland.start", ...)` com `hl.exec_cmd` | `pcall(function() ... dofile(p) end)`, só se o arquivo existe: um arquivo apagado ou quebrado não derruba a config |
| `~/.config/hypr/hyprland.conf` (hyprlang) | `wallpaper-changer.conf`: `exec-once =` | `source = <caminho absoluto>`. Caminho com `#` ou `$` é recusado (comentário e variável no hyprlang) |

- A linha (e um comentário-marcador antes dela) só entra no arquivo do usuário depois do OK na
  janela, que mostra os comandos e as duas linhas. Antes, uma cópia
  `hyprland.<ext>.bak.wallpaper-changer.<epoch>` fica ao lado. Nada mais no arquivo muda, e um
  link (gerenciador de dotfiles) continua link: a escrita vai para o arquivo apontado.
- "Remove integration" tira o marcador e a linha (outra cópia antes) e só então apaga o arquivo
  do app: o `source =` do hyprlang nunca aponta para um arquivo ausente.
- No start, com a linha presente, o arquivo do app é reescrito para o daemon seguir o backend
  em uso. O comando do app continua o do "Set up" (guardado num comentário do arquivo): uma
  cópia rodando de outro lugar (um worktree) não toma o login. Só um arquivo ausente (que
  quebraria o `source =`) recebe o comando da cópia que está rodando. Sem a linha, nada é
  tocado.
- No Omarchy, o grupo só avisa que não há o que configurar, com os botões desligados.
- Com a linha presente e o comando salvo apontando para um caminho que sumiu (um worktree
  removido), o status diz qual e "Set up Hyprland..." volta a ficar ativo: refaz o arquivo
  com a cópia que está rodando, sem segunda linha nem cópia da config.
- O app pode subir duas vezes (exec do Hyprland e autostart XDG via uwsm/dex): o segundo acha o
  lock de instância única e sai (`main`).
- As regras de janela do widget e do mascote continuam em tempo de execução (com tamanho e
  posição), fora do arquivo: a sintaxe estática mudou entre versões do Hyprland.
- Verificado com `Hyprland --verify-config` 0.57 (2026-12-30): a linha Lua com o arquivo
  presente, ausente e quebrado dá "config ok". O hyprlang não dá para verificar no 0.57 (ele lê
  `-c` como Lua).

**Instalação (`scripts/install-linux.sh`):** `scripts/install-linux.sh` instala o desktop no Linux (Arch, Fedora, Debian/Ubuntu, pela `ID`/`ID_LIKE` do `/etc/os-release`). Para cada pacote do sistema (Hyprland, um daemon de wallpaper entre `awww`, `swww` e `hyprpaper`, `hyprlock`, gnome-keyring, Python com `venv`/`tkinter`, fontconfig, wl-clipboard, xdg-user-dirs, git, libxkbcommon e EGL), usa o já instalado, senão o que o gerenciador conhece (`pacman -Si`, `dnf info`, `apt-cache show`). Nunca roda `sudo`: imprime uma linha de install com o que falta, lista à parte o que a distribuição não tem e sai com 2. No Omarchy (`omarchy-shell` no PATH), não pede daemon nem `hyprlock`. Depois exige Python 3.11+, cria o `.venv`, instala o `requirements.txt` e o autostart XDG (`--no-venv`, `--no-autostart`). Testado com gerenciadores falsos (`tests/test_install_linux_script.py`); nesta máquina (Omarchy, Arch), só a checagem de pacotes rodou de verdade.

**Bandeja (`QtTrayIcon`):** a barra do Omarchy mostra StatusNotifierItems, que o
`QSystemTrayIcon` registra e os backends do pystray não (medido em 2026-10-01). O
`QtTrayIcon` toma o lugar do `pystray.Icon` no `TrayApp`, com a parte da interface que ele
usa (`icon`, `visible`, `update_menu`, `run`, `stop`). O menu continua sendo o mesmo
`pystray.Menu`, relido a cada abertura; o pystray só o descreve, com `PYSTRAY_BACKEND=dummy`
forçado. Clique esquerdo roda o item padrão (Settings...). Submenus não são desenhados (o
menu atual não tem). Sem host de StatusNotifierItem, loga um aviso e não há ícone.

**Widget de letra no Hyprland (`HyprlandWidgetWindow`):** usado com `HYPRLAND_INSTANCE_SIGNATURE`
definido e o Qt em Wayland. Com XWayland (`QT_QPA_PLATFORM=xcb`) ou offscreen, a posição não
é gerenciada (só um log).

- Um cliente não se posiciona no Hyprland. Antes de cada exibição, o widget cria por
  `hyprctl eval` (Lua) uma regra de janela para o seu título: flutuante, fixada em todos os
  workspaces, sem roubar o foco, sem borda, sem sombra, sem animação, no monitor, tamanho e
  posição do momento. A regra suprime tela cheia e maximizar. Com o plugin hyprbars
  carregado, desliga a barra de título dele. A regra é refeita a cada exibição porque um
  reload do Hyprland (uma troca de tema faz um) a descarta, e é desligada ao sair.
- Mover e redimensionar pelo app (Reset position) é um dispatch em coordenadas globais.
- O usuário move o widget pelo Hyprland (arrastar, atalho). Uma vez por segundo, o app lê
  `clients` pelo socket do Hyprland (~0,2 ms, timeout de 0,25 s, segundo o código); uma
  posição nova que ficou parada por 1 s é gravada como no Windows (`lyrics_widget_geometry`).
- Sempre por cima: no Hyprland uma janela flutuante fica acima das lado a lado, então não
  existe "atrás das janelas". A janela de configurações troca "Always on top" por um aviso.
- Uma vez por segundo, `activewindow`: se a janela com foco está em tela cheia (valor 2 na
  máscara `fullscreen`; maximizada não conta), o widget se esconde.
- Falhas do `hyprctl` são logadas uma vez até voltar a funcionar; a janela aparece, só não
  onde deveria.

**Outros pontos do Linux:**

- O assistente é o mesmo (Tkinter; sem `tkinter`, o assistente de console). O token vai para
  o Secret Service pelo `keyring`.
- Restart e o updater funcionam como no Windows (§2.2); o updater usa `.venv/bin/python`.
- `NO_WINDOW` (`no_window.py`) vale `CREATE_NO_WINDOW` no Windows e 0 fora dele.
- Não existe exe do Linux: o app roda de um clone com venv.

### 2.9 Compartilhar capa (desktop e Android)

Nas duas plataformas (#37), dentro da regra de paridade. A faixa do wallpaper vira uma
imagem para postar, `story` (1080×1920) ou `square` (1080×1080), com a capa, a faixa e o
artista.

| | Desktop | Android |
|---|---|---|
| Onde abre | `Share cover...` na bandeja e na janela de configurações | Botão "Compartilhar capa" na tela principal |
| Quando | `Poller.on_screen()` tem faixa (tocando ou pausada) | A faixa do `shareTarget` (§2.5) tem álbum e URL da capa |
| Tela | `ShareDialog` (Qt): formato, estilo, controles do estilo próprio, prévia | `CoverShareScreen` (Compose): o mesmo, num ViewModel no escopo da activity |
| Desenho | `render_share_card` (`graphics/share_card.py`), thread `share` | `CoverShare.draw` → `WallpaperComposer.drawUncached` |
| Layout | `share_layout` | `coverShareLayout` (`:core`), port do desktop, conferido contra os números do Python (`CoverShareLayoutTest`) |
| Saída | "Save to Pictures": `capa-<data>-<hora>.png` na pasta Imagens; "Copy": área de transferência | Um JPEG q95 `capa-<ms>.jpg` em `cache/share` → share sheet |

**Layout:** arte de 80% (story) ou 60% (square) da largura, centralizada na horizontal; arte
mais texto centralizados na vertical. O texto é dimensionado como num canvas de 1920 de
altura nos dois formatos (`SHARE_TYPE_HEIGHT`), então o quadrado mostra o mesmo tamanho de
letra do story.

**Estilo (`share_style`):** `wallpaper` desenha com as chaves do wallpaper; `custom`, com as
chaves `share_*` (§3.3). O desktop sempre desenha de uma cópia das settings.

**Regras:**

- A arte é a oficial do Spotify: do cache da arte original (§3.2) ou do CDN. Nunca a miniatura
  local, e nenhuma chamada à API Web.
- Nada é lido nem gravado no cache de bases: um estilo próprio não pode tirar a base do
  wallpaper. `BASE_RENDER_VERSION` e as chaves de cache não mudaram.
- Desktop: o desenho usa o mesmo lock do render do wallpaper (`art_lock`), porque o
  `AlbumArtCache` não é seguro em duas threads. A prévia redesenha 150 ms depois da última
  mudança e, aberta, confere a faixa do wallpaper a cada 1 s.
- Desktop, gravar: na pasta Imagens (Known Folder no Windows, `xdg-user-dir PICTURES` no
  Linux, senão `~/Pictures`). Gravado ao lado e ligado por hard link a um nome livre, então
  nunca sobrescreve; sem hard link, cópia exclusiva.
- Desktop, copiar: pela área de transferência do Qt. Com o Qt fora do Wayland numa sessão
  Wayland com `wl-copy`, pelo `wl-copy --type image/png`.
- `Poller.on_screen` só muda quando o render realmente desenha (faixa com álbum e capa): uma
  faixa pulada por falta de arte não muda o que o compartilhar mostra.
- Android: o arquivo de capa e o de letra têm prefixos próprios (`capa-`, `letra-`); gravar
  um apaga só o anterior do mesmo tipo. A prévia redesenha 150 ms depois da última mudança.

---

## 3. Esquema de dados

### 3.1 Desktop: arquivos locais

Pastas (`config/paths.py`): no Windows, `%APPDATA%` (configuração) e `%LOCALAPPDATA%`
(dados, cache, logs). No Linux, as pastas XDG, cada uma com `SpotifyWallpaperEngine/`:
`$XDG_CONFIG_HOME` (`~/.config`), `$XDG_DATA_HOME` (`~/.local/share`), `$XDG_CACHE_HOME`
(`~/.cache`) e `$XDG_STATE_HOME` (`~/.local/state`). Um valor relativo é ignorado, como manda
a especificação.

**Windows:**

| Caminho | Conteúdo | Escrita |
|---|---|---|
| `%APPDATA%\SpotifyWallpaperEngine\config.json` | `Settings` (dataclass → JSON) | Criado com os padrões. Bandeja, assistente, janela de configurações e widget de letra (thread do Qt) regravam; `save_settings` grava um de cada vez (`_SAVE_LOCK`) |
| `%LOCALAPPDATA%\...\track_index.json` | Índice faixa → álbum | Atômica (`.tmp` + `os.replace`), só quando muda |
| `%LOCALAPPDATA%\...\cache\album_bases\<key>.png` | Base por álbum (sem texto) | Uma vez por chave, PNG `compress_level=1`, gravada ao lado (`.png.tmp`) e renomeada |
| `%LOCALAPPDATA%\...\cache\album_art\<id>.art`, `<id>.colors.json` | Capa original do álbum e suas cores (`{"version": 1, "dominant": [r,g,b], "accents": [[r,g,b],...]}`) (#19) | A capa, na primeira vez que o álbum é desenhado; as cores, quando calculadas. Teto de 60 MB, LRU por mtime, nunca apaga o álbum recém-gravado |
| `%LOCALAPPDATA%\...\cache\wallpaper_{a,b}.png` | Imagem final aplicada | Alternando, a cada faixa |
| `%LOCALAPPDATA%\...\logs\app.log` | Log | Contínua |
| `%LOCALAPPDATA%\...\lockscreen_pending.json` | `{"path": ...}` para a task elevada | A cada render com `sync_lock_screen` |
| Windows Credential Manager (`SpotifyWallpaperEngine` / `default`) | Token OAuth do spotipy (JSON) | `KeyringCacheHandler` |
| `HKCU\...\Run\SpotifyWallpaperEngine` | Autostart (`pythonw main.py`) | `--install-autostart` ou assistente |
| `HKCU\Control Panel\Desktop` | `WallpaperStyle=10`, `TileWallpaper=0` | A cada troca |

**Linux** (os mesmos arquivos de dados, nas pastas XDG):

| Caminho | Conteúdo | Escrita |
|---|---|---|
| `~/.config/SpotifyWallpaperEngine/config.json` | `Settings` | Como no Windows |
| `~/.local/share/SpotifyWallpaperEngine/track_index.json` | Índice faixa → álbum | Como no Windows |
| `~/.cache/SpotifyWallpaperEngine/album_bases/`, `album_art/` | Bases e capas originais | Como no Windows |
| `~/.local/state/SpotifyWallpaperEngine/wallpaper/wallpaper_<ns>.png` | Imagem final aplicada | Um arquivo novo por troca; os antigos são apagados (§2.8) |
| `~/.local/state/SpotifyWallpaperEngine/logs/app.log` | Log | Contínua |
| `~/.local/state/omarchy/current/background` | Link do Omarchy para o fundo (do Omarchy, não do app; sempre a partir de `$HOME`) | Trocado a cada render (§2.8) |
| `$XDG_RUNTIME_DIR/SpotifyWallpaperEngine.lock` | Trava de instância única (`flock`) | Na partida |
| `~/.config/autostart/SpotifyWallpaperEngine.desktop` | Autostart XDG | `--install-autostart` ou assistente |
| `~/.config/hypr/wallpaper-changer.lua` ou `.conf` | Execs do login no Hyprland (do app, sobrescrito por ele) | Grupo Hyprland, com OK; reescrito no start se a linha está no `hyprland.*` |
| `~/.config/hypr/hyprland.<ext>.bak.wallpaper-changer.<epoch>` | Cópia da config do usuário antes de cada mudança | Set up / Remove integration |
| Secret Service (`SpotifyWallpaperEngine` / `default`) | Token OAuth do spotipy (JSON) | `KeyringCacheHandler` |

Nas duas plataformas, a imagem de compartilhar capa vai para a pasta Imagens do usuário, só
quando ele pede (§2.9).

### 3.2 Android: arquivos locais

| Caminho | Conteúdo |
|---|---|
| `files/datastore/settings.json` | `Settings` (kotlinx.serialization, via DataStore) |
| `files/spotify_auth_state.bin` | Estado do AppAuth, criptografado com AES-256-GCM (Tink, chave presa ao Keystore) |
| `files/sync_state/last_track.txt` | Última faixa desenhada (sobrevive à morte do processo) |
| `files/sync_state/track_index.json` | Índice faixa → álbum (DataStore) |
| `files/live_wallpaper/frame.bin` | Último quadro em pixels crus (sem PNG, por custo). Só o mais novo; o quadro da outra tela do dobrável fica só em memória |
| `files/pinned_theme/theme.json`, `art.bin` | Tema fixado (§2.7): JSON versionado (`version` 1, álbum, faixa, URL, cores, `pinned_at_ms`, `art_sha256`) e a capa oficial. Gravação lado a lado + rename, capa primeiro. Fica fora de `Settings`: é estado do app, não configuração. Apagados ao limpar o tema |
| `cacheDir/album_bases/` | Bases por álbum, LRU com teto de 150 MB |
| `cacheDir/album_art/<id>.art`, `<id>.colors` | Capa original do álbum e suas cores (#19). LRU por mtime com teto de 60 MB, nunca apaga o que acabou de gravar. Trocar a capa de um álbum apaga as cores antigas |
| `cacheDir/updates/` | APK de atualização baixado (só um: a pasta é esvaziada antes; `.part` até o SHA-256 conferir) |
| `cacheDir/share/letra-<ms>.jpg`, `capa-<ms>.jpg` | Imagens de compartilhar letra e capa (uma de cada; nome novo a cada vez). Única pasta servida pelo `FileProvider` (`${applicationId}.share`, `res/xml/share_paths.xml`, não exportado, leitura concedida só ao app escolhido) |

Backup automático do Android desligado (`allowBackup=false`). Letras nunca vão para o disco.

**Cache da arte original (#19; desktop `AlbumArtCache`, Android `AlbumArtStore` em `:core`):**

- Um arquivo de capa e um de cores por álbum, nomeados pelo id do álbum (a capa de um álbum
  não muda). Vale para a capa original, antes de qualquer composição; a chave da base
  (§3.4) não mudou.
- `AlbumColors` calcula a cor dominante e os acentos **uma vez cada**, na primeira vez que
  são pedidos; os acentos só quando `mesh` ou `glow` precisam deles. Cada valor novo é
  regravado na hora. Cores com formato inválido são ignoradas e recalculadas.
- Melhor esforço: arquivo ausente, ilegível ou danificado = baixar de novo. Uma capa guardada
  que não decodifica como imagem é descartada (com as cores) e baixada **uma** vez; se a nova
  também falha, o erro segue o caminho normal de falha de desenho.
- Uma cor dominante de "arte ilegível" (fallback `(30, 30, 30)`) nunca é guardada.

**Chaves de assinatura (fora do repositório):**

| Arquivo | Uso |
|---|---|
| `~/.keystores/wallpaper-changer.jks` | Chave de release. Cópia mestre; a CI recebe uma cópia pelos secrets do Environment `release` |
| `~/.keystores/wallpaper-changer-debug.jks` | Chave de debug compartilhada entre o PC e a CI, via `debugStoreFile` |
| `android/keystore.properties` | `storeFile`, `storePassword`, `keyAlias`, `keyPassword` e `debugStoreFile` (opcional). Sem `debugStoreFile`, o debug usa o `~/.android/debug.keystore` da máquina |

**`update.json`** (anexado a cada release pela CI): `channel`, `package`, `versionCode`,
`versionName`, `commit`, `branch` (nome exato), `apk` (nome do asset), `sha256`, `notes`,
`builtAt`. Os campos de versão são lidos do próprio APK (`aapt2`).

### 3.3 Configuração

As chaves são **as mesmas nas duas plataformas** (nomes do desktop em `snake_case`). Cada lado
ignora as chaves que não usa. Valor inválido volta ao padrão só naquele campo.

| Chave | Padrão | Plataforma | Afeta a base? |
|---|---|---|---|
| `client_id` | `""` | ambas | — |
| `redirect_uri`, `scope` | loopback `127.0.0.1:8888` | desktop | — |
| `poll_interval_seconds` | 4.0 | desktop (tick local) | — |
| `use_smtc` / `use_media_session` | true / false | desktop (SMTC no Windows, MPRIS no Linux) / Android | — |
| `fallback_poll_interval_seconds` | 25.0 (Android: 10–300) | ambas | — |
| `art_size_pct` | 0.68 | ambas | sim |
| `corner_radius`, `shadow_blur_radius` | 16, 24 | ambas | sim |
| `show_track_info` | true | ambas | só no Android (reserva espaço no layout) |
| `background_style` | `solid` \| `mesh` \| `blur` | ambas | sim |
| `art_glow` | false | ambas | sim |
| `art_frame` | `none` \| `single` \| `double` (legado `true` → `double`) | ambas | sim |
| `blur_strength` | 26 (0–100) | ambas | sim, só com `blur` |
| `text_card` | `none` \| `glass` | ambas | não (desenhado por faixa) |
| `smooth_transition` | false | ambas (mecanismos diferentes; no Linux, a animação do `omarchy-shell`) | não |
| `sync_lock_screen` | false | ambas (no Linux, sem efeito: §2.8) | não |
| `wallpaper_backend` | `auto` \| `omarchy` \| `awww` \| `swww` (nome antigo do `awww`) \| `hyprpaper` \| `swaybg` | desktop (Linux; lida no start) | não |
| `wallpaper_command` | `""` (texto; outro tipo volta ao padrão) | desktop (Linux; lida no start; preenchido, vence `wallpaper_backend` e o Omarchy) | não |
| `art_offset_y_pct` | 0.0 | Android | sim |
| `paused`, `sync_enabled`, `onboarding_done`, `local_only` | false | Android | não |
| `fallback_resolution`, `log_level` | `[1920,1080]`, `INFO` | desktop | — |
| `lyrics_widget_enabled`, `lyrics_widget_locked`, `lyrics_widget_on_top` | false | desktop | — |
| `lyrics_widget_geometry` | `null` (canto padrão) \| `{"monitor": str, "rect": [x, y, w, h]}` (inteiros, w e h > 0) | desktop | — |
| `theme_widget_background` | `solid` \| `gradient` | Android | não (só o widget do tema; fora também de `frameContent`) |
| `notification_tint` | `off` \| `color` \| `colorized` | Android | não (só a notificação do sync) |
| `lyrics_bubble` | false | Android | não (balão de letra, §2.7) |
| `lyrics_bubble_size` | `small` \| `medium` \| `large` (padrão `medium`) | Android | não |
| `lyrics_bubble_side`, `lyrics_bubble_y` | `right`, 0.3 (fração 0–1 da altura livre, gravada com 3 casas) | Android | não (posição do balão, gravada ao soltar) |
| `share_format` | `story` \| `square` | ambas | não (compartilhar capa, §2.9; guarda a última escolha) |
| `share_style` | `wallpaper` \| `custom` | ambas | não |
| `share_background_style`, `share_art_frame`, `share_art_glow`, `share_text_card` | `blur`, `none`, true, `none` | ambas | não (só com `share_style=custom`; mesmos valores das chaves do wallpaper) |
| `share_blur_strength`, `share_corner_radius` | 40 (0–100), 24 (0–120, px da imagem de 1080 de largura) | ambas | não |

As chaves `lyrics_widget_*` são só do desktop. O Android as ignora (`ignoreUnknownKeys = true`).
O widget de letra do Android não tem chave: existe quando o usuário o põe na tela inicial.
`theme_widget_background`, `notification_tint` e `lyrics_bubble*` são só do Android; o desktop
as ignora. A posição do balão fica em `Settings`, e não num arquivo como o tema fixado, pela
paridade com o `lyrics_widget_geometry` do desktop: é um valor pequeno, gravado raramente.

### 3.4 Chave do cache de bases

```
<album_id>_<W>x<H>_<sha256(inputs)[:12]>         (desktop)
inputs = BASE_RENDER_VERSION | W | H | art_size_pct | corner_radius | shadow_blur_radius
         | background_style | art_glow | art_frame | blur_strength (só com blur)
```

- O Android inclui também a safe area, a densidade, `art_offset_y_pct` e `show_track_info`.
- `BASE_RENDER_VERSION`: desktop **2**, Android **3** (numerações independentes). Incrementar
  quando o desenho da base mudar.
- Setting nova que muda o desenho (Android) precisa entrar em `baseCacheKey` (se muda a base)
  **e** em `frameContent`; senão, imagens velhas são reaproveitadas. O KDoc de `Settings`
  avisa.
- Um id que não seja base62 é trocado por `h` + hash, para não formar caminho.
- Eviction: LRU por mtime até 150 MB, sem nunca apagar a base em uso. No desktop, arquivos no
  formato antigo `<album_id>.png` são apagados.
- A gravação atômica (#32) e a fonte do texto no Linux (#31) não mudaram os pixels da base:
  o texto é desenhado por faixa, fora dela.

### 3.5 Índice faixa → álbum

- Chave: `artista.strip().lower() + "::" + título.strip().lower()`.
- Valor: `(album_id, art_url)`.
- LRU com 5000 entradas (algumas centenas de álbuns, poucas centenas de KB).
- Arquivo: `{"version": 1, "tracks": [[key, album_id, art_url], ...]}`, do menos para o mais
  recente.
- Versão diferente ou arquivo ilegível → começa vazio. Perder o índice custa só uma chamada
  por álbum.
- Álbuns **não verificados** (título divergente depois de 3 tentativas) nunca são gravados.

### 3.6 Modelos em memória

| Tipo | Campos |
|---|---|
| `NowPlaying` | `is_playing`, `track_id`, `album_id`, `art_url`, `track_name`, `artist_name`. No Android também `albumName`, `durationMs` e `artists` (nomes um a um), que só alimentam a busca de letra: podem faltar e ficam fora do `frameContent` |
| `LyricsQuery` / `Lyrics` (Android) | Título, artista(s), álbum, duração → `Text(linhas)`, `Instrumental` ou `NotFound` |
| `LyricsQuery` / `Lyrics` (desktop) | Os mesmos campos → `SyncedLyrics(TimedLine(time_ms, text)...)`, `TextLyrics(linhas)`, `Instrumental` ou `NotFound`. Falha de rede = `LyricsUnavailableError` |
| `TimelineSample` (desktop) | `track_key`, `position_ms`, `observed_at` (monotônico), `duration_ms`, `is_playing`, `rate`, `stamp` (último update do SMTC em epoch, ou `None`) |
| `View` (widget) | `phase`, `lines`, `current` (índice da linha atual, `SYNCED`), `progress` (0..1, `TEXT`) |
| `SmtcNowPlaying` / `LocalTrack` | `title`, `artist`, (`album_*`), `is_playing`. O `MprisWatcher` devolve o mesmo `SmtcNowPlaying` e o mesmo `TimelineSample` |
| `AppStatus` (desktop) | `IDLE`, `RUNNING`, `PAUSED`, `ERROR` |

---

## 4. Decisões técnicas

| Decisão | Motivo |
|---|---|
| Fonte híbrida: local para detectar, API para resolver | A fonte local é grátis e instantânea mas não tem id de catálogo nem arte em alta. A API tem as duas coisas mas atrasa e sofre rate limit |
| Nunca desenhar a miniatura local | 300×300 fica ruim em tela cheia. Melhor manter o wallpaper antigo que mostrar arte errada |
| Tracklist depois do render | O wallpaper não espera por uma chamada que só acelera as outras faixas |
| 5 s entre consultas de álbum novo (SMTC) | Rápido o bastante para pular entre álbuns e bem abaixo do limite de 429 |
| Até 3 tentativas com título divergente | A API atrasa em relação ao app local. Depois disso, nunca desenhar seria pior que arriscar |
| Nenhuma chamada com a tela bloqueada/desligada | Ninguém vê o wallpaper; poupa cota e bateria |
| Android: FGS `specialUse` | Nenhum tipo padrão cobre "seguir a reprodução de outro app". `mediaPlayback` exigiria que o app tocasse mídia |
| Android: MediaSession opcional, nunca a única fonte | Medido no A71: com a reprodução em outro aparelho, a sessão local mostra faixa velha. Além disso, exige acesso a notificações |
| Port fiel do ColorThief em Kotlin | A `Palette` do Android dava cores diferentes das do PC. Paridade visual é requisito |
| Mesh em OKLab, grade pequena, dither Bayer | Mistura sem cinza; custo de miniatura em tela cheia. Arredondar antes de ampliar cria faixas, e ruído aleatório custa 10× mais e incha o PNG |
| Blur e halos numa cópia reduzida | Mesmo resultado visual depois do desfoque, com cerca de metade do custo |
| Cache da base por álbum, texto por faixa | Trocar de faixa custa cerca de 95 ms (desktop 1080p, `solid`) e 7 ms (A71), contra 0,5–2,4 s de um álbum novo |
| Chave de cache pelas *entradas* do layout | O layout depende do tamanho da arte, que só se conhece depois do download que o cache existe para evitar |
| PNG `compress_level=1` | A saída é regravada a cada faixa. Com o dither do mesh, o nível 6 levava 0,2–0,7 s |
| Dois arquivos de saída alternados | O Explorer/DWM não segura lock no arquivo que está sendo escrito |
| Snapshot das settings no render (desktop) | A bandeja e a janela de configurações mudam settings em outra thread. Sem cópia, a chave e o desenho podiam usar estilos diferentes e envenenar o cache |
| Fade no Windows via `IActiveDesktop` + mensagem `0x052C` ao Progman | Único caminho que anima a troca. Sem `AD_APPLY_FORCE`, que falha no Windows 10. Depende das animações do sistema estarem ligadas |
| Fade no Android via live wallpaper próprio | `setBitmap` pisca preto a cada troca, comportamento do sistema. O quadro vai em pixels crus porque codificar PNG custa centenas de ms |
| Tela de bloqueio no Windows via Scheduled Task elevada | A chave `PersonalizationCSP` fica em HKLM. A task pede UAC uma vez só |
| Task apagada ao desligar a opção, e recriada se aponta para outra pasta | Uma task esquecida roda elevada no logon, e uma apontando para outro clone executaria aquele código como administrador |
| Desktop atualiza por `git` no clone do app, só fast-forward na `main` | Sem instalador nem release no PC: o código que roda é o da `main`. Nunca faz merge nem push, e não mexe em mudança local |
| `pip` antes do fast-forward, com o `requirements.txt` lido do git | Se o pip falha, o código fica como estava e não há o que desfazer. A cópia vai para `%TEMP%`, então o arquivo não pode ter linhas relativas (`-r`, `-e .`) |
| Só reinicia se mudou `main.py`, `requirements.txt` ou `src/` | Mudança só em `android/` ou docs entra sem derrubar o app |
| Instância única por mutex nomeado (`Local\`) | Duas instâncias brigariam pelo wallpaper e pelo `config.json`. `Local\` mantém um motor por sessão de logon |
| Exe do Windows na pré-release `desktop`, nunca `latest`, sem tag `r<N>` nem `debug-*` | O app Android lê `releases/latest` e as pré-releases `debug-*`; um exe ali quebraria a atualização dele. Uma só release, substituída a cada push, para não juntar um exe de ~100 MB por merge |
| Exe da tela de bloqueio à parte (`apply-lockscreen.exe`), copiado para a pasta de dados | A task roda a cada faixa, elevada: desempacotar o app inteiro a cada vez custa segundos e ~100 MB de disco. A cópia fica num caminho fixo, então atualizar ou mover o exe não deixa a task apontando para um arquivo velho ou apagado |
| Exe sem auto-update; sem assinatura de código | O updater é git, que o exe não tem. Auto-update pelo Release é um PR à parte (troca do exe em uso + SHA-256). Sem certificado, o SmartScreen avisa na primeira execução |
| Tokens: Credential Manager / Keystore + Tink | Nunca em texto puro no disco. OAuth PKCE, sem client secret |
| Arte só de `https` em `scdn.co`/`spotifycdn.com`, conferido também depois de redirects | Os bytes vão direto ao decodificador de imagem. Uma resposta da API forjada não pode apontá-lo para outro host. Nas 114 capas do índice do desktop, todas vinham de `i.scdn.co`. URL recusada é tratada como falha de download comum |
| Client ID por usuário | Desde 15/05/2025 o Spotify só dá cota estendida a empresas grandes. Cada pessoa usa o próprio app em modo desenvolvimento (Premium, até 5 contas) |
| Android: `targetSdk 36` com `compileSdk 37` | O AndroidX exige compileSdk 37. O target ficou em 36 de propósito (ver `app/lint.xml`) |
| R8 desligado | AppAuth, Tink e a serialização precisariam de regras próprias. A build testada no aparelho é a sem R8 |
| JaCoCo em vez de Kover | Kover 0.9.1 falha com Kotlin 2.4.20 |
| Redesenhar ao mudar o tamanho da tela ou a densidade, não ao rotacionar | O wallpaper só é desenhado na troca de faixa; sem isso, abrir o dobrável mostrava o desenho da tela externa cortado, e fechar mostrava o quadrado da interna cortado nas laterais. Mudar o zoom deixava o texto antigo até a próxima faixa (a chave do cache já incluía a densidade, então só a próxima saía certa) |
| Debug com sufixo `.debug` | Instala ao lado do release sem apagar login e configurações (as chaves de assinatura diferem) |
| `versionCode` = número de commits até o HEAD; clone raso é recusado | O mesmo commit tem o mesmo número no PC e na CI, e todo commit novo na `main` atualiza o app. Num clone raso a contagem voltaria para trás, então o build falha em vez de chutar. Sem git, vale 1 |
| Chave de release só no Environment `release` (deployment branch = `main`) | Código de outra branch (build script, `ci/*.sh`) nunca roda com a chave, diga o workflow o que disser. A chave vira arquivo no `$RUNNER_TEMP` e é apagada logo depois do assemble, mesmo com falha. `verify-apk-cert.sh` confere o SHA-256 do certificado antes de publicar: um APK com outra chave nunca atualizaria o instalado |
| Actions fixadas pelo SHA do commit (tag no comentário) | Uma tag movida não pode alcançar a chave de assinatura |
| Release não publica se já existe um `r<N>` maior | Reexecutar uma execução antiga não pode tornar um build mais velho o "latest" |
| Chave de debug compartilhada entre o PC e a CI | O APK de debug de um atualiza o do outro, sem desinstalar |
| Canais: release em `releases/latest`, debug com uma pré-release por branch | A `main` publica `r<versionCode>`, marcada como latest. Cada branch tem só o build mais novo em `debug-<slug>`. O slug perde a `/`, então o nome exato da branch vai no título e no `update.json` |
| Consultas ao GitHub sem token | Repositório público, e um token no app seria um segredo em todo celular. O limite de 60 por hora basta para um botão manual |
| SHA-256 conferido antes de instalar | O APK precisa ser o que o `update.json` descreve. Se não bater, o arquivo é apagado e nunca vai para o instalador |
| Instalação por sessão do `PackageInstaller` | `ACTION_INSTALL_PACKAGE` está obsoleto desde o Android 10. A sessão devolve um status por código, que a tela traduz |
| Letras do LRCLIB, com o ranking do spotifast | Sem conta nem chave. O ranking já é conhecido; artista e duração tornam improvável um acerto errado |
| Buscar letra só com a tela principal visível | Ninguém compartilha sem abrir o app. O sync em segundo plano não gasta rede nem bateria com letras, e a letra já está pronta quando o botão é tocado |
| Uma resposta em memória, nada em disco | Uma faixa por vez basta para compartilhar. Não guarda texto protegido no aparelho |
| Imagem feita da base em cache do wallpaper | Sem download novo no caso normal, e a imagem tem o mesmo visual do wallpaper. O compartilhamento não mexe em nada do sync |
| JPEG q95 em vez de PNG | 31–42 ms e ~180 KB no A71; o PNG custaria centenas de ms sem ganho visível no Stories/WhatsApp |
| `FileProvider` restrito a `cache/share`, um arquivo | O app escolhido só consegue ler aquela imagem. Não acumula arquivos |
| Estado num ViewModel no escopo da activity | Rotação, dobra e zoom recriam a tela sem perder letra, seleção nem imagem |
| Widget de letra em PySide6-Essentials (Qt) | Janela sem borda, translúcida por pixel, com DPI por monitor e animação. O Tkinter não faz isso bem. O pacote Essentials (QtCore/QtGui/QtWidgets, ~211 MB instalado) evita os Addons (WebEngine, 3D) que o widget não usa |
| Qt na thread principal, pystray numa thread própria | O Qt exige o `QApplication` na thread principal. No Windows o pystray processa as mensagens na thread que o chama, então pode sair dela. Os dois conversam só por sinais enfileirados |
| Camada da janela via `SetWindowPos` | O `WindowStaysOnTopHint` do Qt não chegava ao Windows numa janela já criada (PySide6 6.11.2, visto em 2026-09-28). Para sair do topo é preciso `HWND_NOTOPMOST` antes de `HWND_BOTTOM` |
| Atrás das janelas por padrão | Fica como parte da área de trabalho, sem cobrir o trabalho. "Always on top" é opcional e se esconde em tela cheia |
| Relógio da faixa pela timeline do SMTC, extrapolado localmente | O Spotify atualiza a timeline a cada ~4,5 s (medido em 2026-09-28), e na hora num seek. Entre as amostras, a posição anda pelo `time.monotonic()`, que ignora mudanças no relógio do sistema |
| Timeline de outra faixa conta a partir de 0 | Se a faixa muda e o carimbo da timeline não, a posição é da faixa anterior. Não medido se o Spotify faz isso; a guarda é barata |
| Controller e layout puros, sem Qt | Estados, pedidos de busca, posição e rolagem são testados sem janela |
| Cor do widget tirada da base do wallpaper já em memória | Custa 2–4 ms e não faz uma segunda quantização do ColorThief. O quarto inferior direito é onde o widget começa. Escurecer até 4,5:1 (WCAG AA) mantém o texto branco legível |
| Widget: `/get` só com texto ainda consulta o `/search` atrás de uma versão sincronizada | Texto sem tempos não acompanha a música, então vale uma chamada a mais. O compartilhar do Android continua com o texto do `/get`, porque não precisa de tempos. O selo "Not synced" deixa claro que rolar sem acompanhar é esperado, não um defeito |
| Buscar letra só com o widget ligado; uma resposta em memória | Mesma regra do Android: sem rede gasta à toa e sem texto protegido no disco |
| `_SAVE_LOCK` em `save_settings` | A bandeja, a janela de configurações e a thread do Qt gravam o `config.json`. Sem o lock, duas escritas podiam se misturar no arquivo |
| Janela de configurações no lugar do menu da bandeja (#17) | Um menu fecha a cada clique, então ajustar estilo, blur e glow em sequência era penoso. A janela fica aberta e o Qt já é dono da thread principal |
| `StyleActions` e `AppCommands` sem Qt | A lógica de estilo e as ações do app são testadas sem janela; a `SettingsWindow` só liga botões a elas |
| A janela relê o estado a cada 0,5 s, só visível | A bandeja, o widget de letra e o updater também mudam as settings e o estado. Ler de volta mostra o que realmente aconteceu (UAC recusado volta a desmarcado) em vez do que foi clicado, sem custo com a janela fechada |
| Bandeja só com Settings, Pause, Re-authenticate (em erro) e Exit | Ficam na bandeja o que se quer sem abrir janela e o que salva o usuário quando o app está em erro |
| SMTC aceita `spotify` e `spotifast` no id da sessão (#16) | O `spotifast.exe` é um cliente do Spotify cujo id não contém "spotify"; sem isso o widget de letra não via a faixa |
| Guardar a capa original e as cores por álbum, em disco (#19) | Mudar o estilo muda a chave da base e antes baixava a capa e rodava o ColorThief de novo. Desktop, capa sintética 640×640: 358 ms da dominante + 235 ms dos acentos poupados por troca de estilo, fora o download. **Android não medido no A71** |
| Acentos só quando `mesh`/`glow` pedem | O estilo `solid` só usa a dominante; a paleta de acentos custa ~235 ms (desktop) e não é usada |
| `BASE_RENDER_VERSION` e a chave de cache não mudam com o #19 | Os pixels da base são os mesmos: só muda de onde vêm a capa e as cores |
| Tema fixado congelado (capa e cores), em arquivo próprio fora de `Settings` | É escolha do usuário e não deve mudar com a música. Guardar os bytes da capa mantém o widget e as cores sem rede, mesmo depois da eviction do `AlbumArtStore` |
| SHA-256 da capa dentro do `theme.json` | Um crash entre os dois renames, ou um arquivo danificado, vira "sem tema" em vez de um tema com a capa errada |
| Cores do tema pelo mesmo passe do wallpaper | Mesmas cores do ColorThief portado e das `AlbumColors` guardadas; nada de `androidx.palette` |
| Tema fixado não muda as cores do sistema (removido; decisão do usuário em 2026-12-27) | No A71, a One UI 5.1 não usa as cores do live wallpaper na Paleta de cores, mesmo com `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)` devolvendo as cores do tema (medido com um probe temporário). Não propor de novo sem um aparelho que use essas cores |
| Manter "Cor" e "Colorida" na notificação | Na One UI 5.1, `setColor` pinta só o círculo do ícone e `setColorized` pinta o cartão inteiro. Decisão do usuário: manter as duas |
| Bloco do tema alterna, nunca troca | Um toque que substitui o tema em silêncio é fácil de dar por engano; trocar fica para a tela principal, que mostra o tema novo |
| Widget de letra fora do `SyncEngine`, posição pelo MediaSession dos donos existentes | O sync não pode gastar rede com letra. Um terceiro coletor do MediaSession duplicaria trabalho; o `PlaybackSlot` reaproveita o que o serviço ou o listener já recebem |
| Desenho do widget de letra agendado pela próxima linha, sem tick | O launcher recebe uma atualização por linha, não por segundo. Pausado ou com a tela desligada, nada roda |
| Faixa do widget por título + primeiro artista (`sameTrack`) | A sessão do Spotify e a API Web escrevem colaborações de forma diferente; comparar a `trackKey` inteira deixava o widget vazio nessas faixas |
| "Compartilhar letra" também com a música pausada, pela faixa do wallpaper (#18) | Pausar vira `Idle`, mas o wallpaper continua mostrando a última faixa; a letra é a dessa faixa. Sync pausado, falha de desenho, deslogado e bloqueado ficam sem botão: o wallpaper não está sendo mantido |
| Balão de letra no `AppContainer`, fora do `SyncService` e do `SyncController` | O serviço não roda no modo local, e o `SyncController` só liga e desliga o sync. O balão só precisa saber se o sync está ligado |
| Balão em Views via `WindowManager`, sem serviço próprio | Enquanto está na tela, o processo fica em adj 100 (FGS com o serviço do sync; BFGS no modo local, pelo listener de notificações). Se a One UI o mata em horas: não medido |
| Um `SyncedLyricsCache` para o widget e o balão | Os dois seguem a mesma faixa; caches separados fariam duas buscas no LRCLIB por faixa |
| Posição do balão em `Settings`, como lado + fração da altura | Paridade com o `lyrics_widget_geometry` do desktop; valor pequeno e gravação rara (só ao soltar). A fração, não pixels, devolve o balão ao mesmo lugar depois de rotação ou de abrir o dobrável |
| Espera de 1 s (`HIDE_GRACE_MS`) antes de esconder o balão sem linha | O `isPlaying` da sessão é só `STATE_PLAYING`, e seek, troca de faixa e buffering passam por `PAUSED`/`BUFFERING`. Sem a espera, o balão piscava, a View era recriada e um arraste em andamento era cortado. No A71, pausas de 0,4 e 0,6 s mantêm o balão; uma de 2,5 s o esconde |
| Oculto pelo usuário só até a próxima faixa | Esconder é uma escolha do momento; desligar de vez é o interruptor |
| Notificação própria do balão só no modo local | Com o serviço, a notificação do sync já leva "Ocultar balão". Sem ela, não haveria como esconder o balão além do ✕ |
| CI: testes e build em jobs paralelos; o publish precisa dos dois | Em um job só, testes e build rodavam em sequência. Nada sai publicado com teste falhando |
| CI Android: job `changes` em vez de `paths-ignore`, e um job final `debug` | A proteção da `main` exige o check `debug`; um workflow que não roda não informa nada e trava o merge. Assim uma branch só de desktop/docs pula o build e o `debug` passa |
| CI desktop: `uv` no lugar do `pip`; smoke test por polling do log | O `uv` instala os mesmos requisitos mais rápido e guarda o cache de wheels entre execuções. O app termina de subir quando abre o login do Spotify; esperar 25 s fixos era desperdício |
| CI desktop também no Linux | O app roda no Linux desde #21–#31, mas só o Windows rodava a suíte: uma quebra só do Linux chegava à `main` sem aviso |
| Linux só no Omarchy (Hyprland), não "Linux em geral" | É o sistema do usuário. Wallpaper, tela bloqueada e posição do widget usam comandos e caminhos do Omarchy e do Hyprland, sem camada genérica (§5.2) |
| Peças do sistema escolhidas uma vez em `desktop.py`, com a mesma interface | O `main.py` e o Poller não mudam por plataforma. O Windows continua com exatamente o que tinha |
| MPRIS pelo `jeepney`, não `dbus-python` nem GLib | Python puro, sem dependência de sistema. O `keyring` já o traz para o Secret Service |
| MPRIS lido a cada 1 s, não 2 s como o SMTC | O spotifast não manda `Seeked`; um seek nele só aparece lendo `Position` |
| Wallpaper pelo link do Omarchy + `omarchy-shell background` | O link é o que a tela de bloqueio e um shell reiniciado leem; o shell em execução só relê quando avisado pelo IPC. Assim o app troca o fundo pelo mesmo caminho que o Omarchy usa |
| Um arquivo novo por troca no Linux, em vez de a/b | O shell guarda a imagem por caminho (`Image` do QML com cache); com a/b, voltava a capa de duas faixas atrás |
| Wallpaper do Linux na pasta de estado, não no cache | O link precisa apontar para um arquivo depois de um reboot, mesmo que algo limpe o `~/.cache` |
| Manter por 2 s o wallpaper trocado | Com a transição suave, o shell faz um fade de 420 ms e, em trocas rápidas, ainda lê do disco o fundo de antes da primeira |
| Monitor de menor `id` como "primário" no Hyprland, em pixels físicos | O Hyprland não tem primário. O tamanho entra na chave da base, então não pode seguir o foco. O shell desenha o fundo na resolução cheia do monitor |
| Falha da checagem de bloqueio conta como desbloqueada | Igual aos chamadores do próprio Omarchy. Um "desbloqueado" errado custa uma chamada à API; um "bloqueado" errado, um wallpaper que nunca muda. Enfraquece o invariante de tela bloqueada (§5.2) |
| Tela de bloqueio do Linux sem opção própria | A tela de bloqueio do Omarchy lê o mesmo link do fundo. Todo o módulo vira no-op, então nenhum toggle chega ao `schtasks` nem ao UAC |
| Autostart XDG (`.desktop`), recusando caminhos com `%`, `$`, `'`, `"`, `` ` `` ou `\` | O uwsm roda essas entradas pelo systemd, cujo gerador não roda esses caracteres nem com o escape certo do Desktop Entry |
| Instância única por `flock` em `$XDG_RUNTIME_DIR` | Por usuário e por boot. O kernel solta a trava quando o dono morre, como o mutex abandonado do Windows |
| Bandeja do Linux pelo `QSystemTrayIcon`, menu ainda do pystray (`dummy`) | A barra do Omarchy só mostra StatusNotifierItems, que os backends do pystray não registram. O menu continua um só para as duas plataformas |
| Widget no Hyprland por regra de janela via `hyprctl eval`, refeita a cada exibição | Um cliente Wayland não se posiciona; sem regra, o widget vira um tile e rouba o foco. Um reload do Hyprland descarta a regra |
| Leituras do Hyprland pelo socket, não pelo `hyprctl` | Rodam na thread do Qt uma vez por segundo: ~0,2 ms contra ~7 ms de fork e exec, e um Hyprland travado custa no máximo 0,25 s (números do comentário do código) |
| Fonte do Linux pelo `fc-match sans-serif` | Sem Segoe UI, o texto saía na fonte bitmap do Pillow, de poucos pixels em qualquer tamanho |
| Base danificada é apagada e desenhada de novo; base e imagem final gravadas ao lado e renomeadas (#32) | Um crash no meio da gravação já deixou uma base vazia, e o render falhava em toda faixa daquele álbum |
| Compartilhar capa sem o cache de bases (#37) | Um estilo próprio não pode tirar a base do wallpaper do cache. A capa vem do cache da arte original, então o caso normal não baixa nada |
| Texto do compartilhar capa dimensionado como em 1920 de altura | O quadrado mostra o mesmo tamanho de letra do story, em vez de uma cópia menor |
| Android grava a capa em JPEG q95, como a letra | O PNG custaria centenas de ms no celular (§2.5). O desktop grava PNG |
| Nunca sobrescrever ao gravar a capa (hard link a um nome livre) | Um rename substituiria um arquivo com o mesmo nome; o link falha. Sem hard link, cópia exclusiva |
| `wl-copy` quando o Qt não está no Wayland | Com o Qt em XWayland ou offscreen, a imagem copiada não chega aos apps Wayland |

---

## 5. Estado atual

### 5.1 Pronto (em `main`)

| PR | Entrega |
|---|---|
| #1 | Desktop: híbrido SMTC/API, pré-busca de tracklist, tela de bloqueio, bandeja, assistente de 6 passos |
| #2 | Android M0–M16: OAuth, render, cache, FGS, retomada após reboot/update, tela principal, bloco nas Configurações rápidas, onboarding, MediaSession opcional, modo local, APK assinado |
| #3 | Nas duas plataformas: estilos `mesh`/`blur`, glow, moldura de vidro, cartão de vidro, intensidade do blur, transição suave, cache de 150 MB com LRU, álbum novo em ~5 s, índice faixa → álbum persistido. Desktop: menu Style e Restart na bandeja, Force Sync redesenha até com a música pausada, sem janela de console piscando. Android: `build-apk.ps1` gera e instala o release |
| #4 | Documentação técnica (`PLANNING.md`) |
| #5 | Android: redesenho ao abrir ou fechar dobráveis, um quadro do live wallpaper por forma de tela |
| #6 | CI: canais release/debug no GitHub Releases, `versionCode` = contagem de commits, atualização no app |
| #7 | Android: redesenho ao mudar o tamanho de exibição (zoom/DPI), sem chamada à API. Validado no build de release |
| #9 | Android: "Compartilhar letra" (§2.5). Testado no A71 (Instagram Stories, WhatsApp, rotação durante a seleção) |
| #11 | Desktop: widget de letra sincronizada (§2.6). Seek, resolução, escala e redimensionamento testados pelo usuário em 2026-09-29 |
| #12 | Desktop: atualização pelo clone próprio na `main`, instância única e "Check for updates" na bandeja (§2.2) |
| #13 | Desktop: o toggle da tela de bloqueio apaga a task `SpotifyWallpaperEngine_LockScreen` ao desligar e a reaponta para esta pasta ao ligar; o assistente avisa quando a task continua ligada (§2.2) |
| #14 | Documentação: `PLANNING.md` reflete #11–#13 |
| #15 | Desktop: o menu da tela de bloqueio se atualiza quando o toggle termina (o menu era refeito antes de o UAC ser respondido) |
| #16 | Desktop: o SMTC reconhece o `spotifast.exe` além de `spotify`, então o widget de letra vê a faixa |
| — | Nas duas plataformas: arte baixada só de `https` em `scdn.co`/`spotifycdn.com` (§4) |
| #17 | Desktop: janela de configurações e bandeja enxuta (§2.2). Testes automatizados passam; a janela ainda não foi testada manualmente pelo usuário (confirmado em 2026-10-01) |
| #18 | Android: "Compartilhar letra" também com a música pausada (§2.5). Testado no A71 (debug) |
| #19 | Desktop + Android: cache em disco da capa original e das cores por álbum (§3.1, §3.2). Desktop medido; Android testado à mão no A71 pelo usuário (troca de estilo sem esperar o download) e não medido |
| #20 | Documentação: `PLANNING.md` reflete #15–#19 |
| #21 | Desktop: a suíte roda no Linux; pastas XDG (§3.1); dependências do Windows só no Windows (`requirements.txt` com marcadores) |
| #22 | Desktop Linux: `MprisWatcher` (§2.8). Testado ao vivo com o spotifast (faixa, posição, seek de ±10 s); o `Seeked` do cliente oficial e a troca entre dois clientes tocando juntos não foram testados ao vivo |
| #23 | Documentação: `PLANNING.md` marca #17–#19 como mergeados |
| #25 | Desktop Linux: resolução pelo `hyprctl` (§2.8) |
| #27 | Desktop Linux: tela bloqueada, instância única por `flock` e tela de bloqueio no-op (§2.8). A checagem de bloqueio foi testada ao vivo só com a sessão bloqueada |
| #28 | Desktop Linux: bandeja Qt e ligação no `main.py` (`desktop.py`). Daqui em diante o app roda no Linux |
| #29 | Desktop Linux: autostart XDG, updater com o venv do clone, assistente e token no Secret Service (§2.8) |
| #30 | Desktop Linux: widget de letra no Hyprland (§2.8). Cliques passando com o widget travado e o visual ficaram para teste manual do usuário |
| #31 | Desktop Linux: texto do wallpaper numa fonte do sistema (`fc-match`), não no bitmap do Pillow |
| #32 | Desktop: base danificada no cache é desenhada de novo; base e imagem final gravadas de forma atômica (§2.2) |
| #33 | Desktop: exe do Windows pela CI (§2.3b) |
| #34 | CI: os artefatos da execução são o exe e o `.sha256`, não um zip |
| #35 | Testes: três testes instáveis corrigidos (§5.2) |
| #36 | Desktop: mascote (pendente neste documento, ver o topo) |
| #37 | Desktop + Android: compartilhar capa (§2.9). Os instrumentados do #37 não rodaram no aparelho; copiar e colar à mão no Hyprland e no Windows e os tempos no A71 também não foram testados |
| #38 | Android: tema fixado por música, seção na tela principal, widget do tema, cor na notificação do sync, bloco do tema nas Configurações rápidas e widget de letra sincronizada (§2.7). `:core` com 527 testes. Testado à mão no A71 (One UI 5.1, debug): notificação, os dois widgets e CPU (§5.2). O bloco do tema não foi testado à mão |
| #39–#43 | CI mais rápida (§6): testes e build em paralelo no Windows e no Android, suíte do desktop também no Linux, `pytest -n auto`, `uv`, smoke test por polling, Android debug pulado em pushes só de desktop/docs, `debug-cleanup` sem corrida. O workflow mais lento por push caiu de ~3m25s para ~2m40s |
| #46 | Android: balão de letra flutuante (§2.7). Testado à mão no A71 (One UI, Android 13): sobre o launcher e o YouTube em tela cheia, arraste e encaixe, toque, ✕, tela de bloqueio, rotação, posição após reinstalar, "Ocultar balão" e a notificação própria no modo local. `MainContentTest` 38/38 no A71 |
| #45 | CI: `desktop-tests.yml` no lugar do `linux.yml`; PR gera o exe só quando o build muda (§6) |
| #47 | CI: o `changes` do Android debug compara a branch inteira com a `main` (§6) |
| #48 | Desktop: cópia morta de `MprisWatcher` e `JeepneyBus` removida de `mpris.py`; todo `QtHost` desligado ao fim de cada teste |

### 5.2 Limitações conhecidas

- **Primeira faixa de um álbum novo no Android sem MediaSession:** até ~25 s. O atraso é da
  propagação do próprio Spotify para a API Web (medido: ~12 s em média, 24 s no pior caso).
- **Tela de bloqueio no Android** continua estática e pisca na troca, mesmo com a transição
  suave ligada.
- **Fade no Windows** só aparece com as animações do sistema ligadas. No PC do usuário elas
  estão desligadas. A opção fica em *Configurações › Facilidade de Acesso › Exibição ›
  Mostrar animações no Windows* (no Windows 11: *Acessibilidade › Efeitos visuais*), não em
  *Personalização*.
- **Tracklist:** só a primeira página (50 faixas). Box sets maiores resolvem o resto faixa a
  faixa.
- **Desktop:** só o monitor primário (no Hyprland, o habilitado de menor `id`, §2.8). Não há
  limite de ampliação da arte (a 4K, 640 px viram cerca de 1470 px).
- **Dobráveis (validado em aparelho real):** a primeira abertura com um álbum novo baixa
  a arte de novo (a base do outro tamanho ainda não existe); até o redesenho chegar, o live
  wallpaper mostra o quadro da outra tela cortado. Com a tela de bloqueio sincronizada, ela é
  reaplicada a cada abrir/fechar e pisca. Não se sabe se a One UI guarda wallpapers
  separados por tela nem se aceita `setBitmap` de terceiros nas duas.
- **Atualização no app (debug):** trocar para uma branch com `versionCode` menor que o
  instalado (menos commits) exige desinstalar: o Android recusa o downgrade, e a tela mostra
  `Older`. A lista de branches cobre as 500 releases mais novas (5 páginas), e cada push na
  `main` cria uma release. O Play Protect pede
  para verificar os builds de debug antes de instalar.
- **`versionCode` por contagem de commits** só cresce sempre enquanto a `main` recebe merge
  commits. Um squash ou rebase-merge de uma branch longa pode deixar o release da CI com
  `versionCode` menor que o de um build local daquela branch.
- **Rotação da pré-release de debug** (apaga e recria): a branch fica sem build por alguns
  segundos e, se a criação falhar, até o próximo push. Limitação aceita.
- **`debug-cleanup.yml`** (apaga as pré-releases de branches removidas) só dispara depois de
  estar na `main`: eventos `delete` e `schedule` rodam o workflow da branch padrão.
- **Celular deitado:** o sistema mostra o retrato cortado e o texto some. Decisão do usuário:
  manter.
- **DPI muito baixo** (densidade ≤ ~1,8 numa tela de 1080 px) deixa `sw` ≥ 600dp: o celular
  vira "tablet" e ganha canvas quadrado. Não medido; medir no A71.
- **Zoom no Android < 12:** a densidade vem dos resources da window context, que podem ficar
  presos à configuração da criação. Não tratado.
- **Cache da arte original (#19):** o custo no Android não foi medido no A71. Os testes
  instrumentados de `WallpaperComposerTest`, inclusive os do #19, rodaram e passaram no A71
  em `581ac8a`. O cache só evita download e cálculo de cor; a base do estilo novo ainda
  é composta (0,5–2,4 s).
- **Compartilhar letra (#9):**
  - (#18) o botão aparece com a música pausada, pela faixa do wallpaper. **Limite:**
    a faixa vem da memória; depois de reiniciar o app com a música já pausada não há
    `onScreen`, e o botão volta quando uma faixa voltar a tocar (`Showing`);
  - o LRCLIB é mantido pela comunidade: a letra pode faltar ou estar errada. A comparação
    solta aceita trechos contidos ("love" em "lovesong"), mantida pela paridade com o
    spotifast;
  - com a arte pequena, o cartão também fica pequeno: o piso da fonte e a seleção ficam
    limitados ao que cabe (a tela abre no primeiro verso que cabe sozinho);
  - a busca da própria tela de compartilhar roda no `viewModelScope`, não sob `STARTED`: se
    o usuário sair, ela pode continuar até o `callTimeout` de 20 s;
  - bitmaps de prévias antigas ficam para o GC de propósito (reciclar um que o Compose
    ainda pode estar desenhando é mais arriscado);
  - `LyricsPrefetch.state` não tem mais leitor em produção (a tela usa `watch()`). Mantido.
- **Atualização do desktop (#12):**
  - exige o app rodando de um clone git na `main`, sem mudança local nem commits locais; fora
    disso o item mostra o motivo e não faz nada;
  - a busca usa o `origin` do clone, sem token: sem rede ou sem acesso ao repositório, a falha
    aparece no rótulo do item;
  - pacotes que o pip já atualizou ficam atualizados se o fast-forward falhar depois. Os
    requisitos usam `>=`, então o código antigo segue funcionando com eles.
- **Tela de bloqueio no desktop (#13):** desligar a opção com o UAC recusado deixa a task e a
  opção ligadas. O assistente avisa; a janela de configurações mostra o checkbox como ficou
  (o estado real, não o clique) e o motivo vai para o log. Mudar o app de pasta
  recria a task na próxima vez que a opção for ligada, com um UAC.
- **Widget de letra (#11):**
  - não testado com um segundo monitor de DPI diferente (o usuário tem um monitor só). Trocar
    resolução e escala e redimensionar o widget foram testados pelo usuário em 2026-09-29, sem
    problemas;
  - não medido se o Spotify troca a faixa antes da timeline (a guarda conta a partir de 0);
  - só segue o Spotify desktop, via SMTC ou MPRIS. Com `use_smtc` desligado ou reprodução em
    outro aparelho, não há posição para seguir;
  - a dependência nova pesa ~211 MB instalada.
- **Desktop no Linux (#21–#31):**
  - **só Omarchy (Hyprland).** Precisa do link `~/.local/state/omarchy/current/background`, do
    `omarchy-shell`, do `omarchy-hyprland-session-locked` e do `hyprctl`. Em outra
    distribuição ou compositor: o wallpaper não é aplicado (`WallpaperUnavailable`: pasta do
    link ausente; loga uma vez e não esquece a faixa),
    a resolução cai em `fallback_resolution`, o bloqueio vem do `hyprlock` ou do `LockedHint`
    (§2.8) e
    o widget fica com a posição que o compositor der (sem regra do Hyprland). No Hyprland sem
    Omarchy, o wallpaper vai por `awww`/`swww`, `hyprpaper` ou `swaybg` (§2.8), ainda não
    testados numa distro de verdade; o resto (bloqueio, widget, autostart) segue como acima;
  - **falha na checagem de bloqueio = desbloqueada.** No Omarchy: com timeout ou com saída 2 (por exemplo, o app iniciado sem
    `HYPRLAND_INSTANCE_SIGNATURE`), o Poller trata a sessão como desbloqueada e pode chamar a
    API Web com a tela bloqueada. Isso enfraquece o invariante "nenhuma chamada com a tela
    bloqueada". O efeito fica no caminho sem fonte local (Spotify fechado ou tocando em outro
    aparelho), o único em que o Poller consulta o bloqueio (§2.2). O log avisa uma vez. O caso
    "desbloqueado" da checagem não foi testado ao vivo (#27). Sem Omarchy: um bloqueador que não
    é o `hyprlock` e não marca o `LockedHint`, ou o logind ilegível, também conta como
    desbloqueado. Não medido se o `hyprlock` marca o `LockedHint`, nem o caminho travado numa
    distro de verdade;
  - a tela de bloqueio sempre mostra o wallpaper (mesmo link); não dá para desligar só ela
    pelo app;
  - o widget fica sempre por cima e só é posicionado com o Qt em Wayland. Cliques passando com
    o widget travado: falta teste manual (#30);
  - sem host de StatusNotifierItem na barra, não há ícone na bandeja; a janela de
    configurações só abre por ele;
  - um caminho do app com `%`, `$`, `'`, `"`, `` ` `` ou `\` impede o autostart (erro ao instalar);
  - a CI roda a suíte no Ubuntu (job `linux` do `desktop-tests.yml`, §6), sem Hyprland nem
    Omarchy de verdade;
  - não há pacote nem exe do Linux: roda de um clone com venv.
- **Compartilhar capa (#37):**
  - diferenças aceitas: o desktop grava PNG na pasta Imagens ou copia; o Android usa a share
    sheet. A prévia do desktop segue a troca de faixa; a tela do Android fica na faixa em que
    foi aberta;
  - os instrumentados do #37 (`CoverShareModelTest`, `CoverShareScreenTest` e os novos de
    `WallpaperComposerTest`) não rodaram no aparelho. Copiar e colar à mão no Hyprland e no
    Windows: falta teste manual. Tempos no A71: não medidos.
- **Teste instável no Linux:** `test_the_layer_is_set_on_windows_itself_whenever_the_window_shows`
  (`test_lyrics_widget_host.py`) falhou em 2 de 5 rodadas da suíte completa nesta revisão
  (`3f7ee25`) e passa sozinho. Desde o #48, todo `QtHost` é desligado ao fim de cada teste; se
  isso resolve este caso: não verificado.
- **Teste instável (já existia, também na `main` limpa):** `test_onboarding_wizard.py` falha
  nesta máquina com o erro Tk "can't read text.tcl". No CI do Windows o Tcl às vezes não lê o
  próprio `init.tcl`/`tk.tcl` ao abrir uma raiz Tk ("couldn't read file ...: No error",
  `tcl_findLibrary`), e a raiz seguinte no mesmo processo abre. A fixture do teste tenta a raiz
  até 5 vezes, e o `windows.yml` roda o arquivo até 3 vezes em processos novos.
- **Tema fixado e widgets (§2.7), teste manual no A71 (One UI 5.1, build debug):**
  - notificação: "Cor" (`setColor`) pinta só o círculo do ícone; "Colorida" (`setColorized`)
    deixa o cartão inteiro na cor do tema. As duas ficam (§4);
  - os dois widgets aparecem no launcher da One UI e são desenhados. O de letra troca de
    linha nas cores do tema. Logo depois de pular a música, mostra "Nada tocando" até o
    wallpaper alcançar a faixa nova (menos de 25 s nesse teste): esperado, por causa do
    `sameTrack`;
  - o bloco do tema não foi testado à mão;
  - CPU aproximada: 0,47 s em 180 s (cerca de 0,26% de um núcleo), com tela ligada, música,
    live wallpaper, os dois widgets e o sync. Bateria em horas e com a tela desligada: não
    medido;
  - testes instrumentados (`:app:connectedDebugAndroidTest`) rodados no A71 num build que
    ainda tinha as cores do sistema: 165 testes, 164 passaram e o `DesktopColorParityTest`
    foi pulado (sem as capas, §5.2 "Lacunas de teste"). O `MainContentTest` passou inteiro.
    O HEAD atual não rodou no aparelho; dele só saíram os 2 testes do aviso das cores;
  - `sameTrack` cobre os formatos de colaboração dos testes; não conferido no aparelho como o
    MediaSession do Spotify escreve o artista frente à API Web em faixas reais;
  - o widget de letra só segue a reprodução neste aparelho, com "Reagir na hora" e acesso a
    notificações. Depois de reiniciar o app com a música pausada, não há `onScreen` nem
    timeline até a próxima faixa ou play;
  - o compartilhar e o widget de letra têm caches separados: a mesma faixa pode gerar duas
    buscas no LRCLIB.
- **Balão de letra (§2.7):**
  - some enquanto a tela do próprio app está visível (entre `onStart` e `onStop` da
    `MainActivity`), para não cobrir os interruptores dele; decidido em 2026-12-30 e conferido
    no A71 pelo usuário no mesmo dia (#49): some com o app aberto e volta ao sair;
  - se a One UI mata o processo em horas com o balão na tela: não medido. Bateria: não medida;
  - a permissão "Sobrepor a outros apps" é restrita na Play Store; o app é distribuído pelo
    GitHub Releases;
  - só segue a reprodução neste aparelho, com "Reagir na hora" e acesso a notificações, como
    o widget de letra.
- **Lacunas de teste:** `SpotifyAuth` e `SyncController` sem testes (precisariam de
  Robolectric). Serviço, receiver e bloco só foram verificados manualmente no aparelho.
  `DesktopColorParityTest` precisa de capas reais fora do repositório, então a paridade de cor
  com o PC é conferida à mão.

### 5.3 Próximas prioridades

1. **Tema fixado e widgets no A71** (§2.7, §5.2): testar o bloco do tema à mão, medir a
   bateria do widget de letra em horas e rodar os instrumentados no HEAD.
2. **Compartilhar capa** (#37, §5.2): rodar os instrumentados no A71 e testar copiar e colar
   à mão no Hyprland e no Windows.
3. **Medir o cache da arte original no A71** (#19, §5.2). Os instrumentados já passaram no
   aparelho.
4. **Documentar o mascote** (#36) neste documento.

Entregues: o port do desktop para Linux (Omarchy/Hyprland, #21–#31, mergeado em
2026-10-23); "Compartilhar letra" com a música pausada (#18) e o cache em disco da arte
original e das cores (#19), mergeados em 2026-09-30.

Descartados por decisão do usuário (2026-09-24): limite de ampliação da arte no desktop,
wallpaper por monitor e testes com Robolectric para `SpotifyAuth` e `SyncController`.

---

## 6. Build e testes

| Alvo | Comando |
|---|---|
| Desktop: rodar | Windows: `.venv\Scripts\python main.py`; Linux: `.venv/bin/python main.py` (`--setup`, `--install-autostart`, `--uninstall-autostart`) |
| Desktop: testes | Windows: `.venv\Scripts\pytest`; Linux: `QT_QPA_PLATFORM=offscreen .venv/bin/pytest -q` (os testes do widget criam um `QApplication`: precisam do PySide6 instalado). `-n auto` (pytest-xdist, no `requirements.txt`) roda em todos os núcleos |
| Desktop: exe | `scripts\build-exe.ps1` (só Windows, §2.3b) |
| Android: lógica pura | `cd android && ./gradlew :core:test` (cobertura: `:core:jacocoTestReport`) |
| Android: app | `./gradlew :app:testDebugUnitTest`, `:app:connectedDebugAndroidTest` (celular desbloqueado e com a tela ligada), `:app:lintDebug` |
| Android: release | `android/build-apk.cmd` (gera, confere a assinatura, copia para `android/dist/`, instala por USB se pedido) |
| Android: versão | `./gradlew -q :app:printVersion` → `versionCode=<commits> sha=<7> branch=<nome>` |

A chave de assinatura e o `keystore.properties` ficam fora do repositório. **Sem a chave não
é possível atualizar o app instalado.**

`versionName` = `0.1.0` + sufixo: ` (<sha>)` no release e ` (<sha>, <branch>)` no debug.

**CI (GitHub Actions, `.github/workflows/`):**

| Workflow | Gatilho | O que faz |
|---|---|---|
| `release.yml` | push na `main`; manual (o job só roda na `main`, com `environment: release`) | Versão, testes e lint numa só execução do Gradle → assina com a chave de release → apaga a chave → confere o certificado → publica `r<versionCode>` como latest, se não houver um `r<N>` maior. Um release por vez, nunca cancelado no meio |
| `debug.yml` | push em qualquer branch menos a `main`; manual | `changes` → `check` (versão, testes e lint) e `build` (assina com a chave de debug compartilhada → apaga a chave → confere) em paralelo → `publish` (apaga e recria a pré-release `debug-<slug>`, título = nome da branch) → `debug`. Um push novo cancela o anterior da mesma branch |
| `windows.yml` ("Windows exe") | push na `main` que mexe no desktop; PR só quando o build muda (`requirements.txt`, `build-exe.ps1`, scripts de smoke, `apply_lockscreen.py`, o próprio workflow); manual | `test` (só fora de PR) e `build` em paralelo → `publish` na pré-release `desktop`, só na `main` (§2.3b) |
| `desktop-tests.yml` ("Desktop tests") | push na `main` e PR que mexem no desktop; manual | Só testes. `linux`: Ubuntu, `xvfb-run -a python -m pytest -q -n auto` com `QT_QPA_PLATFORM=offscreen` (o assistente Tk precisa de um display). `windows` (só fora de push, porque na `main` o `windows.yml` já testa): a suíte do Windows com o retry do Tk. Não gera nem publica nada |
| `debug-cleanup.yml` | branch apagada, toda segunda às 04:17 UTC, manual | Apaga as pré-releases `debug-*` cuja branch (pelo título) não existe mais. Uma execução por vez (`concurrency`); uma release já apagada por outra execução não é erro |

**`debug.yml` em detalhe:**

- `changes` compara a branch inteira com o merge-base da `main` (#47: comparar só com o
  push anterior deixava passar sem build uma mudança Android cuja execução foi cancelada
  por um push seguinte só de docs). Manual sempre gera o APK. Se só mudaram `main.py`, `requirements.txt`, `pytest.ini`, `src/`, `tests/`,
  `scripts/`, `docs/`, `*.md` ou os workflows `windows.yml`, `desktop-tests.yml` e
  `debug-cleanup.yml`, `check`, `build` e `publish` são pulados: o APK seria o mesmo, e a
  branch fica sem pré-release `debug-<branch>` nova. Manual sempre gera APK.
- `debug` é o check exigido pela proteção da `main`. Passa se todos os jobs anteriores
  passaram ou foram pulados; falha senão. Por isso o filtro fica num job, não num
  `paths-ignore`: um workflow que não roda não informa o check.
- `publish` precisa de `check` e `build`: branch com teste falhando não ganha pré-release.

**Desktop (`windows.yml`, `desktop-tests.yml`):** Python 3.11, requisitos instalados com `uv`
(`astral-sh/setup-uv`, cache de wheels por `requirements.txt`). O Windows roda a suíte com
`-n auto`, sem `test_onboarding_wizard.py`, e depois esse arquivo sozinho até 3 vezes, em
processos novos (flake do Tk, §5.2). PR que mexe no desktop roda os testes no Linux e no
Windows; o exe e o smoke test só rodam em PR quando o build muda, e sempre na `main` antes
de publicar (#45). Uma mudança em `src/` que só quebra o exe congelado aparece no build da
`main`, e a pré-release `desktop` fica no exe anterior até a correção; para gerar o exe num
PR: `gh workflow run windows.yml --ref <branch>`. Um push novo no mesmo PR cancela a
execução anterior.

Tempos medidos depois do #39–#43: o workflow mais lento por push caiu de ~3m25s para ~2m40s;
o smoke test do exe, de 25 s para 9–10 s; a instalação, de 23–28 s para 10–15 s. Gerar o
exe em PR só quando o build muda (#45): PR de desktop com mudança em `src/` ~2m18s → ~1m03s.

Os de build do Android usam `fetch-depth: 0` (o `versionCode` precisa do histórico
completo), JDK 17 e actions fixadas pelo SHA do commit (as do desktop também). Um passo com
`if: always()` apaga `$RUNNER_TEMP/*.jks` e o `keystore.properties` logo depois do assemble.

Scripts em `android/ci/`:

| Script | Função |
|---|---|
| `write-signing.sh` | Recria as chaves no `$RUNNER_TEMP` a partir dos secrets e escreve o `keystore.properties`. Os secrets de release são tudo ou nada |
| `verify-apk-cert.sh <release\|debug> <apk>` | Falha se o SHA-256 do certificado não for o esperado para o canal (valores públicos, fixos no script) |
| `write-update-json.sh <canal> <apk> <dir>` | Copia o APK como `wallpaper-changer-<versionCode>.apk` e gera o `update.json` ao lado |
| `debug-tag.sh <branch>` | Nome da tag: `debug-` + slug (minúsculas, dígitos, `.` e `-`) |

Secrets (os `.jks` em base64):

| Onde | Secrets |
|---|---|
| Environment `release` (deployment branch = `main`) | `RELEASE_KEYSTORE_B64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_PASSWORD` |
| Repositório | `DEBUG_KEYSTORE_B64` |

O alias
(`wallpaper-changer`) vai como texto no `release.yml`: como secret, o GitHub mascararia o
nome do repositório em todos os logs.
