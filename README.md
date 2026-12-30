# Spotify Dynamic Wallpaper Engine

[![Windows exe](https://github.com/arthur044/wallpaper-changer/actions/workflows/windows.yml/badge.svg?branch=main)](https://github.com/arthur044/wallpaper-changer/actions/workflows/windows.yml)
[![Desktop tests](https://github.com/arthur044/wallpaper-changer/actions/workflows/desktop-tests.yml/badge.svg?branch=main)](https://github.com/arthur044/wallpaper-changer/actions/workflows/desktop-tests.yml)
[![Android release](https://github.com/arthur044/wallpaper-changer/actions/workflows/release.yml/badge.svg?branch=main)](https://github.com/arthur044/wallpaper-changer/actions/workflows/release.yml)

Troca o wallpaper (e, se você quiser, a tela de bloqueio) pela capa do álbum que está
tocando no Spotify, com o nome da faixa e do artista embaixo.

São duas implementações com o mesmo comportamento e o mesmo visual: o **desktop** (Python,
Windows e Linux com Hyprland) e o **Android** (Kotlin, em [`android/`](android/README.md)). Uso
pessoal.

## Recursos

**Em todas as plataformas**

- Fundo na cor da capa: sólido, gradiente (`mesh`) ou a própria capa desfocada (`blur`).
- Brilho na cor da capa, moldura de vidro, cartão de vidro atrás do texto e cantos
  arredondados.
- Troca de faixa dentro de um álbum já visto sem nenhuma chamada à API.
- Compartilhar capa: uma imagem Story (1080×1920) ou quadrada (1080×1080) da faixa do
  wallpaper, com prévia.
- Widget de letra sincronizada, pelo [LRCLIB](https://lrclib.net).

**Windows**

- Ícone na bandeja e janela de configurações.
- Lê a faixa pela sessão de mídia do Windows (SMTC), sem rede.
- Tela de bloqueio opcional, por uma tarefa agendada (pede o UAC uma vez).
- Widget de letra atrás das janelas (some com Win+D) ou sempre na frente.
- Exe pronto, sem precisar de Python.

**Linux (Hyprland, com ou sem Omarchy)**

- Ícone na bandeja (StatusNotifierItem) e a mesma janela de configurações.
- Lê a faixa pelo MPRIS (D-Bus), do Spotify oficial ou do spotifast.
- No Omarchy, troca o fundo pelo caminho dele, então a tela de bloqueio já mostra a capa. Sem
  Omarchy, pelo `awww`/`swww`, `hyprpaper` ou `swaybg`, ou por um comando seu.
- Widget de letra flutuando por cima, em todos os workspaces; some quando a janela em foco
  está em tela cheia.
- Inicia com a sessão (XDG autostart; no Hyprland sem Omarchy, pelo **Set up Hyprland...**).

**Android**

- Wallpaper e tela de bloqueio direto pelo sistema.
- Detecção na hora opcional, pela sessão de mídia (pede acesso a notificações).
- Volta a sincronizar sozinho depois de reiniciar o celular ou atualizar o app.
- Compartilhar letra, tema fixado por música, widgets da tela inicial (tema e letra) e balão
  de letra por cima de outros apps.
- Atualização pelo próprio app.

Detalhes do Android no [README do Android](android/README.md).

## Como funciona

- A **sessão de mídia local** diz o que está tocando (SMTC no Windows, MPRIS no Linux,
  MediaSession no Android). Não gasta rede.
- A **API Web do Spotify** só entra para resolver um álbum que o app ainda não conhece, ou
  quando não há sessão local (Spotify fechado, reprodução no celular ou via Connect). Ao
  resolver um álbum, o app busca a lista de faixas dele, então pular para outra faixa do
  mesmo álbum não faz nova chamada.
- A arte é **sempre a imagem oficial do Spotify**, em alta resolução. A miniatura da sessão
  local nunca é desenhada. Faixa sem álbum resolvido deixa o wallpaper como está.
- Com a tela bloqueada e sem sessão local, nenhuma chamada à API.
- O fundo de cada álbum é desenhado uma vez e guardado em cache. Trocar de faixa dentro do
  álbum só redesenha o texto.

Arquitetura, cache, decisões e limitações: [PLANNING.md](PLANNING.md).

## Antes de começar: um app no Spotify

Todas as versões usam o **seu** app do Spotify, em modo de desenvolvimento:

1. Crie um app no [painel do Spotify](https://developer.spotify.com/dashboard).
2. Cadastre o Redirect URI. Desktop: `http://127.0.0.1:8888/callback`. Android: veja o
   [README do Android](android/README.md).
3. Copie o Client ID. O assistente de primeira execução pede esse valor.

O dono do app precisa de **Spotify Premium**, e o modo de desenvolvimento aceita até **5
contas** por app. Não dá para embutir um Client ID compartilhado: desde 15/05/2025 o
Spotify só concede cota estendida a empresas com 250 mil usuários ativos por mês.

## Instalação

### Windows: exe

Cada merge em código do desktop na `main` publica o `SpotifyWallpaperEngine.exe` na
pré-release [`desktop`](../../releases/tag/desktop), com o `.sha256` ao lado. Para conferir:

```
certutil -hashfile SpotifyWallpaperEngine.exe SHA256
```

Baixe, execute e siga o assistente. O exe não é assinado: o SmartScreen avisa na primeira
vez (*Mais informações › Executar assim mesmo*).

O exe não tem clone git, então **não tem "Check for updates"**: para atualizar, baixe o exe
novo. Configuração, cache e logs ficam nos mesmos lugares da versão com Python.

### Windows: com Python

Requer Windows 10/11 e Python 3.11+.

```
python -m venv .venv
.venv\Scripts\pip install -r requirements.txt
.venv\Scripts\python main.py
```

### Linux (Hyprland)

O alvo é o **Hyprland**, em qualquer distribuição. No **Omarchy** tudo vem pronto: o app usa
o link de fundo, o `omarchy-shell` e a checagem de tela bloqueada dele. No Hyprland sem
Omarchy, o wallpaper vai pelo `awww` (o antigo `swww`, com fade), pelo `hyprpaper` ou pelo
`swaybg`, e a tela bloqueada vem do `hyprlock` ou do `LockedHint` do logind. GNOME, KDE, Sway
e X11 não têm suporte próprio: o campo `wallpaper_command` (abaixo) serve de saída.

**Instalação pelo script (Arch, Fedora, Debian/Ubuntu):**

```
git clone https://github.com/arthur044/wallpaper-changer.git
cd wallpaper-changer
scripts/install-linux.sh
```

O script confere os pacotes do sistema e **não roda `sudo`**. Se faltar algo, ele mostra o
comando (`pacman`, `dnf` ou `apt`) com só o que o repositório da distribuição tem, e para.
Rode o comando e o script de novo. O que a distribuição não tem (por exemplo, o `hyprland` no
Ubuntu 24.04) aparece numa lista à parte. Depois, ele cria o `.venv`, instala o
`requirements.txt` e o autostart XDG (`--no-venv` e `--no-autostart` pulam essas partes).

O Hyprland sem Omarchy não roda o autostart XDG. Abra as configurações do app, grupo
**Hyprland**, e clique em **Set up Hyprland...**. O app grava um arquivo próprio
(`~/.config/hypr/wallpaper-changer.lua` ou `.conf`) que sobe o daemon do wallpaper e o app no
login, e acrescenta **uma linha** ao seu `hyprland.lua`/`hyprland.conf` só depois do seu OK,
com uma cópia do arquivo antes. **Remove integration** tira a linha.

**Instalação à mão.** Requer:

- Hyprland; no Omarchy, nada mais do Hyprland;
- fora do Omarchy: `awww` (ou `swww`), `hyprpaper` ou `swaybg`, e o `hyprlock`;
- Python 3.11+ com `venv` e `tkinter`, para o assistente gráfico (sem ele, o assistente roda
  no terminal);
- um Secret Service ativo (por exemplo, o gnome-keyring), onde o token fica guardado;
  no Hyprland sem Omarchy não há desbloqueio do chaveiro pelo login (PAM): a primeira vez que
  o token é guardado pode pedir a senha do chaveiro, ou falhar sem o `gcr`, e aí o login do
  Spotify é pedido a cada início (não medido);
- `fc-match` (fontconfig), para a fonte do texto;
- opcionais: `wl-copy` (wl-clipboard), para o **Copy** do compartilhar capa com o Qt fora do
  Wayland, e `xdg-user-dir`, para achar a pasta Imagens.

```
python -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/python main.py
```

Não há exe nem pacote: o app roda do clone, com o venv. O "Check for updates" atualiza esse
clone (`git`) e usa o Python do `.venv`. Para iniciar com a sessão, marque a opção no
assistente ou rode `.venv/bin/python main.py --install-autostart` (e, fora do Omarchy, o
**Set up Hyprland...**).

O `requirements.txt` instala só o que cada sistema usa: `pywin32` e `winsdk` no Windows,
`jeepney` (MPRIS e logind) no Linux. O **PySide6-Essentials** (Qt) entra nos dois e ocupa
~211 MB instalado.

### Android

A CI publica o APK em [GitHub Releases](https://github.com/arthur044/wallpaper-changer/releases):
a release `r<versionCode>`, marcada como *Latest*, sai a cada push na `main`. Baixe o `.apk`
e abra no celular. Depois disso, o app se atualiza pela seção "Atualizações" da tela
principal. Build próprio e assinatura: [README do Android](android/README.md).

## Primeira execução no desktop

Um assistente conduz 6 passos:

1. **Criar o app no Spotify**: abre o painel de desenvolvedor no navegador.
2. **Cadastrar o Redirect URI**: mostra `http://127.0.0.1:8888/callback` com botão de
   copiar. Sem esse passo o login falha; é o erro mais comum.
3. **Informar o Client ID**: valida os 32 caracteres e grava no `config.json`.
4. **Entrar na conta**: login OAuth (PKCE) no navegador. O token vai para o chaveiro do
   sistema, não para um arquivo.
5. **Verificar**: uma consulta ao Spotify confirma que está tudo certo.
6. **Opções finais**: iniciar com o Windows ("Iniciar com a sessão" no Linux) e, só no
   Windows, sincronizar a tela de bloqueio.

Para rodar de novo (trocar de conta, token revogado): `python main.py --setup`, ou o botão
**Setup...** da janela de configurações.

## Uso no desktop

Clique no ícone da bandeja (ou em **Settings...** no menu dele) para abrir a janela de
configurações:

- **Reprodução:** Pause/Resume, Sync now e Share cover...
- **Estilo do wallpaper:** fundo, blur, brilho, moldura, cartão de vidro e transição suave.
- **Tela de bloqueio:** só no Windows. No Omarchy ela já mostra o wallpaper; com outro backend,
  ela fica com o fundo dela (no hyprlock, o `path` do background no `hyprlock.conf`).
- **Hyprland** (só no Linux): status, **Set up Hyprland...**, **Remove integration**, a escolha
  do backend do wallpaper e o `wallpaper_command`.
- **Lyrics widget:** Show, Lock position, Always on top (só no Windows) e Reset position.
- **App:** Check for updates, Re-authenticate, Setup..., Restart e Exit.

**Widget de letra.** A linha atual fica destacada e a letra rola junto, no fundo da cor do
álbum. Dá para arrastar e redimensionar, e a posição é lembrada por monitor. Sem letra
sincronizada no LRCLIB (comum em música brasileira), mostra o texto simples rolando com o
selo **"Not synced"**. A letra só é buscada com o widget ligado e fica só em memória.
Precisa do Spotify desktop aberto (SMTC ou MPRIS) para saber em que ponto a música está.
Vem desligado.

**Compartilhar capa.** **Share cover...** monta a imagem da faixa do wallpaper, tocando ou
pausada, com o estilo do wallpaper ou um próprio. **Save to Pictures** grava
`capa-<data>-<hora>.png` na pasta Imagens; **Copy** copia para a área de transferência.

### Flags de linha de comando

```
python main.py --setup                  # reabre o assistente
python main.py --install-autostart      # Windows: HKCU Run; Linux: ~/.config/autostart/SpotifyWallpaperEngine.desktop
python main.py --uninstall-autostart
python main.py --apply-lockscreen       # interno: chamado pela tarefa agendada, não use à mão
```

### Onde ficam os arquivos

| | Windows | Linux |
|---|---|---|
| Configuração | `%APPDATA%\SpotifyWallpaperEngine\config.json` | `~/.config/SpotifyWallpaperEngine/config.json` |
| Cache (bases, arte) | `%LOCALAPPDATA%\SpotifyWallpaperEngine\cache\` | `~/.cache/SpotifyWallpaperEngine/` |
| Logs | `%LOCALAPPDATA%\SpotifyWallpaperEngine\logs\` | `~/.local/state/SpotifyWallpaperEngine/logs/` |

No Linux valem as variáveis `XDG_*_HOME`, quando definidas.

<details>
<summary><b>Configuração (<code>config.json</code>)</b></summary>

A janela de configurações cobre o uso normal. Estes são os campos do arquivo:

| Campo | Padrão | Significado |
|---|---|---|
| `client_id` | `""` | Client ID do app Spotify (obrigatório) |
| `redirect_uri` | `http://127.0.0.1:8888/callback` | Precisa bater com o Redirect URI registrado no app Spotify |
| `poll_interval_seconds` | `4.0` | Tick local barato: com que frequência o app reavalia o bloqueio e a sessão local. Sem custo de rede |
| `use_smtc` | `true` | Usa a sessão local (SMTC no Windows, MPRIS no Linux). `false` força polling puro na API Web |
| `fallback_poll_interval_seconds` | `25.0` | Intervalo da API Web sem sessão local (Connect/celular, ou Spotify fechado). Valor baixo demais arrisca o rate limit (429) |
| `art_size_pct` | `0.68` | Tamanho da arte como fração da altura da tela |
| `corner_radius` | `16` | Arredondamento dos cantos da arte, px |
| `shadow_blur_radius` | `24` | Blur da sombra, px |
| `show_track_info` | `true` | Desenha faixa e artista embaixo da arte |
| `background_style` | `"solid"` | `"solid"` (cor predominante), `"mesh"` (gradiente com 2 a 4 cores da capa) ou `"blur"` (a capa desfocada, escurecida nas bordas) |
| `art_glow` | `false` | Troca a sombra preta por um brilho na cor mais vibrante da capa |
| `blur_strength` | `26` | Desfoque do fundo `"blur"`, de 0 (quase nítido) a 100 |
| `art_frame` | `"none"` | Moldura de vidro: `"none"`, `"single"` ou `"double"`. A capa encolhe para caber, sem mover o texto |
| `smooth_transition` | `false` | Troca com o fade do sistema: no Windows, o do próprio Windows (se falhar, troca na hora); no Omarchy, a animação do `omarchy-shell`; com `awww`/`swww`, um fade de 0,4 s; `hyprpaper` e `swaybg` trocam na hora |
| `text_card` | `"none"` | Cartão atrás do texto: `"none"` ou `"glass"`. Só com `show_track_info` |
| `sync_lock_screen` | `false` | Também aplica na tela de bloqueio do Windows (tarefa agendada elevada, UAC uma vez). Sem efeito no Linux |
| `wallpaper_backend` | `"auto"` | Linux: quem aplica o wallpaper. `"auto"` tenta Omarchy, `awww`/`swww`, `hyprpaper` e `swaybg`; um nome fixo vence até o Omarchy. Lido no início |
| `wallpaper_command` | `""` | Linux: comando próprio, sem shell; `{path}` vira o arquivo (sem ele, o arquivo vai no fim). Preenchido, vence o `wallpaper_backend`. Ex.: `gsettings set org.gnome.desktop.background picture-uri file://{path}` |
| `lyrics_widget_enabled` | `false` | Mostra o widget de letra |
| `lyrics_widget_locked` | `false` | Trava o widget no lugar; os cliques passam por ele |
| `lyrics_widget_on_top` | `false` | Widget sempre na frente (só Windows; no Hyprland ele sempre fica na frente) |
| `lyrics_widget_geometry` | `null` | Onde o widget ficou: `{"monitor": ..., "rect": [x, y, largura, altura]}`. `null` = canto padrão |
| `share_format` | `"story"` | Formato do compartilhar capa: `"story"` ou `"square"` (guarda a última escolha) |
| `share_style` | `"wallpaper"` | `"wallpaper"` (o estilo do wallpaper) ou `"custom"` (as chaves `share_*` abaixo) |
| `share_background_style`, `share_art_frame`, `share_art_glow`, `share_text_card` | `"blur"`, `"none"`, `true`, `"none"` | Estilo próprio do compartilhar capa, com os mesmos valores das chaves do wallpaper |
| `share_blur_strength`, `share_corner_radius` | `40`, `24` | Desfoque (0–100) e cantos da arte (0–120 px, numa imagem de 1080 de largura) do estilo próprio |
| `log_level` | `"INFO"` | Nível de log |

</details>

## Privacidade

- Sem client secret: o login é OAuth com PKCE.
- O token nunca fica em texto puro no disco. Windows: Credential Manager. Linux: Secret
  Service, pelo `keyring`. Android: Keystore + Tink.
- A letra fica só em memória.

## Desenvolvimento

| Ação | Comando |
|---|---|
| Testes do desktop (Linux) | `QT_QPA_PLATFORM=offscreen .venv/bin/pytest -q` (`-n auto` roda em todos os núcleos) |
| Testes do desktop (Windows) | `.venv\Scripts\pytest` |
| Exe do Windows | `scripts\build-exe.ps1` (precisa de `pip install pyinstaller==6.22.3`) |
| Android, lógica pura | `cd android && ./gradlew :core:test` |
| Android, app | `./gradlew :app:testDebugUnitTest` e `:app:lintDebug` |

Canais da CI: push na `main` gera a release `r<versionCode>` do Android e o exe na
pré-release `desktop`; outras branches geram a pré-release `debug-<branch>` do Android.
Detalhes em [PLANNING.md](PLANNING.md) §6.

### Estrutura

```
main.py                    entrypoint, ligação das peças
src/config/                Settings (dataclass) e pastas (%APPDATA%/%LOCALAPPDATA% no Windows, XDG no Linux)
src/onboarding/            assistente de configuração (estado puro, passos, UI Tkinter)
src/spotify/               cliente da API Web, poller (sessão local + API), auth, índice faixa -> álbum
src/os_integration/        peças por sistema (desktop.py escolhe): SMTC/MPRIS, bloqueio, wallpaper
                           (Windows/Omarchy), tela de bloqueio, autostart, instância única, Hyprland, bandeja
src/graphics/              desenho do wallpaper e do compartilhar capa (Pillow)
src/lyrics/                cliente do LRCLIB, parse de LRC, relógio da faixa
src/lyrics_widget/         widget de letra (Qt)
src/settings_window/       janela de configurações (Qt)
src/share/                 compartilhar capa (Qt): prévia, gravar na pasta Imagens, copiar
tests/
android/                   port Android (Kotlin): :core puro + :app
```

## Documentação

- [PLANNING.md](PLANNING.md): arquitetura, dados e cache, decisões, estado e limitações,
  build e CI.
- [android/README.md](android/README.md): instalação, permissões, build e assinatura do
  Android.
