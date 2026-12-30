import main
from src.config.settings import Settings


def test_a_second_start_exits_cleanly_without_running_the_app(monkeypatch):
    # Hyprland's exec and the session's XDG autostart (uwsm, dex) can both
    # start the app: the one that finds the lock taken leaves quietly.
    ran = []
    monkeypatch.setattr("sys.argv", ["main.py"])
    monkeypatch.setattr(main, "load_settings", lambda: Settings(client_id="id"))
    monkeypatch.setattr(main, "setup_logging", lambda level: None)
    monkeypatch.setattr(main, "needs_onboarding", lambda client_id: False)
    monkeypatch.setattr(main.single_instance, "acquire", lambda: None)
    monkeypatch.setattr(main, "_run_app", lambda settings: ran.append(1) or 0)

    assert main.main() == 0
    assert ran == []
