"""Unit tests for engine updates that turn out not to work."""

import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

import overlay_loader  # noqa: E402


class OverlayTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        path, modules = list(sys.path), dict(sys.modules)
        self.addCleanup(lambda: (sys.path.__setitem__(slice(None), path), sys.modules.clear(),
                                 sys.modules.update(modules), overlay_loader._loaded.clear()))

    def add(self, version="99.0", package="", adapter="def self_check():\n    pass\n"):
        folder = self.root / "yt_dlp" / version
        (folder / "yt_dlp").mkdir(parents=True)
        (folder / "yt_dlp" / "__init__.py").write_text(package)
        (folder / "overlay.json").write_text("{}")
        (self.root / "yt_dlp" / "current").write_text(version)
        (folder / "fake_adapter.py").write_text(adapter)
        bridge = type(sys)("engine_bridge")
        bridge._MODULES = {"yt_dlp": "fake_adapter"}
        sys.modules["engine_bridge"] = bridge
        for name in [n for n in sys.modules if n == "fake_adapter" or n.split(".")[0] == "yt_dlp"]:
            del sys.modules[name]
        self.assertEqual(["yt_dlp"], overlay_loader.install(str(self.root)))

    @property
    def bad(self):
        return (self.root / "yt_dlp" / "BAD").exists()

    def test_working_update_is_kept(self):
        self.add()
        self.assertTrue(overlay_loader.verify(str(self.root), "yt_dlp"))
        self.assertFalse(self.bad)

    def test_update_that_imports_but_lacks_something_is_dropped(self):
        self.add(adapter="def self_check():\n    import yt_dlp\n    yt_dlp.gone\n")
        self.assertFalse(overlay_loader.verify(str(self.root), "yt_dlp"))
        self.assertTrue(self.bad)
        self.assertEqual([], overlay_loader.install(str(self.root)))

    def test_mismatch_during_a_job_drops_the_update(self):
        self.add()
        overlay_loader.report_failure("yt_dlp", KeyError("user"))
        overlay_loader.report_failure("yt_dlp", AttributeError("'NoneType' object has no attribute 'get'"))
        self.assertFalse(self.bad)
        wrapped = RuntimeError("x")
        wrapped.__cause__ = AttributeError("module 'yt_dlp' has no attribute 'gone'")
        overlay_loader.report_failure("yt_dlp", wrapped)
        self.assertTrue(self.bad)

    def test_versions(self):
        outdated = lambda ours, theirs: overlay_loader._is_outdated("/x/" + ours, theirs)  # noqa: E731
        self.assertTrue(outdated("4.17.post1", "4.18"))
        self.assertTrue(outdated("4.17", "4.17.0"))
        self.assertTrue(outdated("4.17", "4.17.post1"))
        self.assertFalse(outdated("4.17.post1", "4.17"))
        self.assertFalse(outdated("4.18", "4.17.post3"))


if __name__ == "__main__":
    unittest.main()
