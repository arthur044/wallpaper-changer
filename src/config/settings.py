import dataclasses
import json
import logging
import threading
from dataclasses import dataclass, field
from typing import List, Optional

from src.config.paths import config_file

logger = logging.getLogger(__name__)

DEFAULT_REDIRECT_URI = "http://127.0.0.1:8888/callback"
DEFAULT_SCOPE = "user-read-currently-playing user-read-playback-state"

BACKGROUND_STYLES = ("solid", "mesh", "blur")
ART_FRAMES = ("none", "single", "double")
TEXT_CARDS = ("none", "glass")
# Quem aplica o wallpaper no Linux (só desktop). "auto": Omarchy, awww/swww,
# hyprpaper, swaybg, o primeiro disponível. "swww" é o nome antigo do awww.
WALLPAPER_BACKEND_CHOICES = ("auto", "omarchy", "awww", "swww", "hyprpaper", "swaybg")
SHARE_FORMATS = ("story", "square")
SHARE_STYLES = ("wallpaper", "custom")


@dataclass
class Settings:
    client_id: str = ""
    redirect_uri: str = DEFAULT_REDIRECT_URI
    scope: str = DEFAULT_SCOPE
    # Tick local barato: com que frequência o poller reavalia o estado de
    # bloqueio da tela e o snapshot em cache do SMTC. Não custa nenhuma
    # chamada de rede, então é seguro manter baixo.
    poll_interval_seconds: float = 4.0
    # Detecta troca de faixa/álbum via sessão SMTC do Windows do app desktop
    # do Spotify (src/os_integration/smtc.py) em vez de fazer polling na API
    # Web do Spotify - custo de rede zero e detecção quase instantânea, mas
    # só enxerga reprodução local no desktop, não celular/Connect/outros
    # dispositivos. A arte renderizada NUNCA vem da thumbnail local do SMTC
    # (ela é baixa resolução, 300x300) - é sempre a imagem oficial do
    # Spotify: ao ver uma faixa nova, o Poller faz uma chamada throttled à
    # API Web pra pegar o album_id real + arte em alta resolução, e mais uma
    # pra buscar a tracklist inteira do álbum, indexando cada faixa por
    # "artista::nome" (ver Poller._track_to_album/_resolve_and_cache_album).
    # Assim, pular direto pra qualquer outra faixa desse álbum - mesmo sem
    # ter passado pelas anteriores - é reconhecido na hora, sem nova chamada.
    # Enquanto uma faixa não resolve, o wallpaper atual é mantido em vez de
    # mostrar imagem que não seja do Spotify. Defina False para forçar polling
    # puro via API
    # Web (ex.: se o SMTC se mostrar instável numa máquina).
    use_smtc: bool = True
    # Com que frequência chamar a API Web do Spotify quando o SMTC não tem
    # sessão ativa do Spotify (app desktop fechado, ou use_smtc=False) - o
    # caminho de fallback que cobre reprodução via celular/Connect/outros
    # dispositivos. Mantido bem acima de poll_interval_seconds porque essa
    # é a chamada que pode disparar o rate limiting (429) do Spotify se
    # feita com frequência demais. Também é pulada por completo enquanto a
    # estação está bloqueada e não há sessão SMTC ativa, já que não há nada
    # para mostrar nem motivo para gastar requisições.
    fallback_poll_interval_seconds: float = 25.0
    art_size_pct: float = 0.68
    corner_radius: int = 16
    shadow_blur_radius: int = 24
    show_track_info: bool = True
    # Fundo atrás da arte: "solid" (cor predominante, o visual original),
    # "mesh" (gradiente suave com 2 a 4 cores da capa) ou "blur" (a própria
    # capa cobrindo a tela, desfocada e escurecida nas bordas).
    background_style: str = "solid"
    # Sombra da arte na cor mais vibrante da capa, em vez de preta.
    art_glow: bool = False
    # Cartão atrás do título/artista: "none" ou "glass" (vidro fosco).
    text_card: str = "none"
    # Moldura de vidro em volta da arte: "none", "single" (uma borda) ou
    # "double" (duas). A arte encolhe para caber nela, então o conjunto ocupa
    # o mesmo espaço e o texto não se mexe.
    art_frame: str = "none"
    # Troca o wallpaper pelo caminho que o Windows anima (fade), quando as
    # animações do sistema estão ligadas; se falhar, troca na hora como antes.
    smooth_transition: bool = False
    # Intensidade do desfoque do fundo "blur", de 0 (quase nítido) a 100 (uma
    # nuvem de cor). 26 é o visual original. O escurecimento das bordas é fixo.
    blur_strength: int = 26
    fallback_resolution: List[int] = field(default_factory=lambda: [1920, 1080])
    log_level: str = "INFO"
    sync_lock_screen: bool = False
    # Linux: quem aplica o wallpaper (WALLPAPER_BACKEND_CHOICES). Uma escolha
    # fixa vence até o Omarchy; lida uma vez, no start.
    wallpaper_backend: str = "auto"
    # Linux: um comando próprio para aplicar o wallpaper, sem shell; {path} vira
    # o arquivo (sem {path}, ele vai no fim). Preenchido, vence wallpaper_backend
    # e o Omarchy. Lido uma vez, no start.
    wallpaper_command: str = ""
    # Widget de letra (só no desktop). Ligado pela janela de configurações; travado,
    # os cliques passam por ele; "sempre na frente" em vez de atrás das janelas.
    lyrics_widget_enabled: bool = False
    lyrics_widget_locked: bool = False
    lyrics_widget_on_top: bool = False
    # Onde o usuário deixou o widget: {"monitor": id do monitor, "rect":
    # [x, y, largura, altura]}. None = posição padrão (canto inferior direito
    # do monitor principal), que também vale se esse monitor sumir.
    lyrics_widget_geometry: Optional[dict] = None
    # Mascote (só no desktop): um cavaleiro em pixel art com um balão que fala a
    # linha da letra sincronizada; sem letra, notas e instrumentos. Mesma busca
    # de letra do widget. Travado, os cliques passam; sempre por cima.
    mascot_enabled: bool = False
    mascot_locked: bool = False
    # Onde o usuário deixou o mascote, no formato de lyrics_widget_geometry
    # (o tamanho vem da escala). None = canto inferior esquerdo do principal.
    mascot_geometry: Optional[dict] = None
    # Quantos pixels de tela por pixel do sprite, de 1 a 12.
    mascot_scale: int = 4
    # Compartilhar capa: a faixa do wallpaper como imagem, "story" (1080x1920)
    # ou "square" (1080x1080). Guarda a última escolha feita na prévia.
    share_format: str = "story"
    # "wallpaper" desenha com o estilo do wallpaper; "custom", com as chaves
    # share_* abaixo (mesmos valores válidos das chaves do wallpaper). Nada
    # disso entra na chave do cache da base: o share nunca grava nele.
    share_style: str = "wallpaper"
    share_background_style: str = "blur"
    share_art_frame: str = "none"
    share_art_glow: bool = True
    share_text_card: str = "none"
    share_blur_strength: int = 40
    share_corner_radius: int = 24

    @classmethod
    def from_dict(cls, data: dict) -> "Settings":
        known_fields = {f.name for f in dataclasses.fields(cls)}
        filtered = {k: v for k, v in data.items() if k in known_fields}
        for key, default in (
            ("blur_strength", _DEFAULT_BLUR_STRENGTH),
            ("share_blur_strength", _SHARE_BLUR_STRENGTH),
        ):
            if key in filtered:
                filtered[key] = _clamp_blur_strength(filtered[key], key, default)
        if "share_corner_radius" in filtered:
            filtered["share_corner_radius"] = _clamp_share_corner_radius(filtered["share_corner_radius"])
        for key in ("lyrics_widget_geometry", "mascot_geometry"):
            if key in filtered:
                filtered[key] = _valid_widget_geometry(filtered[key], key)
        if "wallpaper_command" in filtered and not isinstance(filtered["wallpaper_command"], str):
            logger.warning("Invalid wallpaper_command=%r in config, using default", filtered["wallpaper_command"])
            del filtered["wallpaper_command"]
        if "mascot_scale" in filtered:
            filtered["mascot_scale"] = _clamp_mascot_scale(filtered["mascot_scale"])
        frame = filtered.get("art_frame")
        if isinstance(frame, bool):
            filtered["art_frame"] = _LEGACY_FRAME[frame]
        return cls(**_drop_invalid_choices(filtered))


# Campos de escolha fechada: um valor fora da lista é descartado (volta ao
# padrão) em vez de chegar ao renderer. Só o campo inválido é afetado.
_CHOICES = {
    "background_style": BACKGROUND_STYLES,
    "text_card": TEXT_CARDS,
    "art_glow": (True, False),
    "art_frame": ART_FRAMES,
    "smooth_transition": (True, False),
    "wallpaper_backend": WALLPAPER_BACKEND_CHOICES,
    "lyrics_widget_enabled": (True, False),
    "lyrics_widget_locked": (True, False),
    "lyrics_widget_on_top": (True, False),
    "mascot_enabled": (True, False),
    "mascot_locked": (True, False),
    "share_format": SHARE_FORMATS,
    "share_style": SHARE_STYLES,
    "share_background_style": BACKGROUND_STYLES,
    "share_art_frame": ART_FRAMES,
    "share_art_glow": (True, False),
    "share_text_card": TEXT_CARDS,
}


def _valid_widget_geometry(value, key: str = "lyrics_widget_geometry") -> Optional[dict]:
    """{"monitor": str, "rect": [x, y, w, h]} com largura e altura positivas;
    qualquer outra coisa volta ao padrão (None)."""
    if value is None:
        return None
    rect = value.get("rect") if isinstance(value, dict) else None
    monitor = value.get("monitor") if isinstance(value, dict) else None
    numbers_ok = (
        isinstance(rect, list)
        and len(rect) == 4
        and all(isinstance(n, int) and not isinstance(n, bool) for n in rect)
    )
    if not isinstance(monitor, str) or not numbers_ok or rect[2] <= 0 or rect[3] <= 0:
        logger.warning("Invalid %s=%r in config, using default", key, value)
        return None
    return {"monitor": monitor, "rect": list(rect)}

BLUR_STRENGTH_RANGE = (0, 100)
_DEFAULT_BLUR_STRENGTH = 26


def _clamp_blur_strength(value, key: str, default: int) -> int:
    # bool é subclasse de int em Python: True não é uma intensidade.
    if isinstance(value, bool) or not isinstance(value, int):
        logger.warning("Invalid %s=%r in config, using default", key, value)
        return default
    low, high = BLUR_STRENGTH_RANGE
    return min(high, max(low, value))


_SHARE_BLUR_STRENGTH = 40
# Raio dos cantos da arte no share, em px de uma imagem de 1080 de largura.
SHARE_CORNER_RADIUS_RANGE = (0, 120)
_DEFAULT_SHARE_CORNER_RADIUS = 24


def _clamp_share_corner_radius(value) -> int:
    if isinstance(value, bool) or not isinstance(value, int):
        logger.warning("Invalid share_corner_radius=%r in config, using default", value)
        return _DEFAULT_SHARE_CORNER_RADIUS
    low, high = SHARE_CORNER_RADIUS_RANGE
    return min(high, max(low, value))


MASCOT_SCALE_RANGE = (1, 12)
_DEFAULT_MASCOT_SCALE = 4


def _clamp_mascot_scale(value) -> int:
    if isinstance(value, bool) or not isinstance(value, int):
        logger.warning("Invalid mascot_scale=%r in config, using default", value)
        return _DEFAULT_MASCOT_SCALE
    low, high = MASCOT_SCALE_RANGE
    return min(high, max(low, value))


# A moldura já foi uma chave liga/desliga; configs dessa época continuam valendo.
_LEGACY_FRAME = {True: "double", False: "none"}


def _drop_invalid_choices(data: dict) -> dict:
    valid = {}
    for key, value in data.items():
        allowed = _CHOICES.get(key)
        # type() e não "in": 1 == True, e "1" não é um bool válido.
        if allowed is not None and not any(type(value) is type(a) and value == a for a in allowed):
            logger.warning("Invalid %s=%r in config, using default", key, value)
            continue
        valid[key] = value
    return valid


def load_settings() -> Settings:
    path = config_file()
    if not path.exists():
        settings = Settings()
        save_settings(settings)
        logger.info("No config found, created default at %s", path)
        return settings

    try:
        with path.open("r", encoding="utf-8") as fh:
            data = json.load(fh)
        return Settings.from_dict(data)
    except (json.JSONDecodeError, OSError) as exc:
        logger.error("Failed to read config at %s (%s), falling back to defaults", path, exc)
        return Settings()


# A bandeja e o widget de letra (thread do Qt) salvam cada um da sua thread:
# um de cada vez, para as duas escritas não se misturarem no arquivo.
_SAVE_LOCK = threading.Lock()


def save_settings(settings: Settings) -> None:
    path = config_file()
    with _SAVE_LOCK:
        try:
            with path.open("w", encoding="utf-8") as fh:
                json.dump(dataclasses.asdict(settings), fh, indent=2)
        except OSError as exc:
            logger.error("Failed to write config at %s (%s)", path, exc)
