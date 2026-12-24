import errno
import subprocess
from datetime import datetime
from pathlib import Path

from PIL import Image

from src.share import output
from src.share.output import save_card


def _now():
    return datetime(2026, 12, 24, 10, 30, 5)


def test_save_card_names_the_file_by_date_and_time(tmp_path):
    path = save_card(Image.new("RGB", (8, 8)), tmp_path / "Pictures", now=_now)

    assert path == tmp_path / "Pictures" / "capa-20261224-103005.png"
    assert Image.open(path).size == (8, 8)


def test_save_card_never_overwrites(tmp_path):
    first = save_card(Image.new("RGB", (8, 8)), tmp_path, now=_now)
    second = save_card(Image.new("RGB", (8, 8)), tmp_path, now=_now)

    assert first != second
    assert second.name == "capa-20261224-103005-2.png"
    assert sorted(p.name for p in tmp_path.iterdir()) == ["capa-20261224-103005-2.png", "capa-20261224-103005.png"]


def test_pictures_dir_reads_xdg_user_dir(monkeypatch, tmp_path):
    monkeypatch.setattr(output.sys, "platform", "linux")
    monkeypatch.setattr(
        output.subprocess,
        "run",
        lambda *a, **k: subprocess.CompletedProcess(a, 0, stdout=f"{tmp_path}/Imagens\n", stderr=""),
    )

    assert output.pictures_dir() == tmp_path / "Imagens"


def test_pictures_dir_falls_back_when_xdg_answers_home(monkeypatch):
    monkeypatch.setattr(output.sys, "platform", "linux")
    monkeypatch.setattr(
        output.subprocess,
        "run",
        lambda *a, **k: subprocess.CompletedProcess(a, 0, stdout=f"{Path.home()}\n", stderr=""),
    )

    assert output.pictures_dir() == Path.home() / "Pictures"


def test_pictures_dir_falls_back_without_xdg_user_dir(monkeypatch):
    monkeypatch.setattr(output.sys, "platform", "linux")

    def missing(*args, **kwargs):
        raise FileNotFoundError("xdg-user-dir")

    monkeypatch.setattr(output.subprocess, "run", missing)

    assert output.pictures_dir() == Path.home() / "Pictures"


def test_wl_copy_sends_a_png(monkeypatch):
    seen = {}

    def fake_run(args, input=None, **kwargs):
        seen["args"], seen["input"], seen["kwargs"] = args, input, kwargs
        return subprocess.CompletedProcess(args, 0, stdout=b"", stderr=b"")

    monkeypatch.setattr(output.subprocess, "run", fake_run)

    assert output.copy_with_wl_copy(Image.new("RGB", (4, 4))) is True
    assert seen["args"] == ["wl-copy", "--type", "image/png"]
    assert seen["input"].startswith(b"\x89PNG")
    # No pipes: the forked wl-copy would keep them open and run() would hang.
    assert "capture_output" not in seen["kwargs"]
    assert seen["kwargs"]["stdout"] is subprocess.DEVNULL
    assert seen["kwargs"]["stderr"] is subprocess.DEVNULL


def test_wl_copy_failure_is_reported(monkeypatch):
    monkeypatch.setattr(
        output.subprocess, "run", lambda args, **k: subprocess.CompletedProcess(args, 1, stdout=b"", stderr=b"no")
    )

    assert output.copy_with_wl_copy(Image.new("RGB", (4, 4))) is False


def test_wl_copy_needs_a_wayland_session(monkeypatch):
    monkeypatch.setattr(output.sys, "platform", "linux")
    monkeypatch.delenv("WAYLAND_DISPLAY", raising=False)

    assert output.wl_copy_available() is False


def test_save_card_takes_the_next_name_when_another_writer_wins(tmp_path, monkeypatch):
    real_link = output.os.link

    def racing_link(source, target):
        if Path(target).name == "capa-20261224-103005.png" and not Path(target).exists():
            Path(target).write_bytes(b"someone else")  # appears between the check and the move
        return real_link(source, target)

    monkeypatch.setattr(output.os, "link", racing_link)

    path = save_card(Image.new("RGB", (8, 8)), tmp_path, now=_now)

    assert path.name == "capa-20261224-103005-2.png"
    assert (tmp_path / "capa-20261224-103005.png").read_bytes() == b"someone else"
    assert not list(tmp_path.glob("*.tmp"))


def test_save_card_works_without_hard_links(tmp_path, monkeypatch):
    def no_links(source, target):
        raise OSError(errno.EPERM, "operation not permitted")

    monkeypatch.setattr(output.os, "link", no_links)
    (tmp_path / "capa-20261224-103005.png").write_bytes(b"old")

    path = save_card(Image.new("RGB", (8, 8)), tmp_path, now=_now)

    assert path.name == "capa-20261224-103005-2.png"
    assert Image.open(path).size == (8, 8)
    assert (tmp_path / "capa-20261224-103005.png").read_bytes() == b"old"
    assert not list(tmp_path.glob("*.tmp"))


def test_save_card_without_hard_links_never_overwrites_a_late_file(tmp_path, monkeypatch):
    def no_links(source, target):
        # The name gets taken right after the link fails.
        Path(target).write_bytes(b"late") if Path(target).name.endswith("103005.png") else None
        raise OSError(errno.EXDEV, "cross-device link")

    monkeypatch.setattr(output.os, "link", no_links)

    path = save_card(Image.new("RGB", (8, 8)), tmp_path, now=_now)

    assert path.name == "capa-20261224-103005-2.png"
    assert (tmp_path / "capa-20261224-103005.png").read_bytes() == b"late"


def test_save_card_reports_a_real_failure_without_a_second_try(tmp_path, monkeypatch):
    import pytest

    tries = []

    def full_disk(source, target):
        tries.append(target)
        raise OSError(errno.ENOSPC, "no space left on device")

    monkeypatch.setattr(output.os, "link", full_disk)

    with pytest.raises(OSError):
        save_card(Image.new("RGB", (8, 8)), tmp_path, now=_now)
    assert len(tries) == 1
    assert not list(tmp_path.glob("capa-*"))
    assert not list(tmp_path.glob("*.tmp"))


def test_save_card_without_hard_links_leaves_no_half_file(tmp_path, monkeypatch):
    import pytest

    def no_links(source, target):
        raise OSError(errno.EPERM, "operation not permitted")

    def disk_fills_up(src, dst):
        dst.write(b"\x89PNG half")
        raise OSError(errno.ENOSPC, "no space left on device")

    monkeypatch.setattr(output.os, "link", no_links)
    monkeypatch.setattr(output.shutil, "copyfileobj", disk_fills_up)

    with pytest.raises(OSError):
        save_card(Image.new("RGB", (8, 8)), tmp_path, now=_now)
    assert list(tmp_path.iterdir()) == []
