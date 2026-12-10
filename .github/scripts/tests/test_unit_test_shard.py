import importlib.util
from pathlib import Path
import unittest

MODULE = Path(__file__).resolve().parents[1] / "unit-test-shard.py"
SPEC = importlib.util.spec_from_file_location("unit_test_shard", MODULE)
shard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(shard)


class UnitTestShardTest(unittest.TestCase):
    def test_every_test_class_runs_in_exactly_one_shard(self):
        classes = shard.test_classes()
        self.assertGreater(len(classes), 200, "run from the repository root")
        shards = [classes[index::3] for index in range(3)]
        self.assertEqual(sorted(name for part in shards for name in part), sorted(classes))
        self.assertEqual(len(set(name for part in shards for name in part)), len(classes))

    def test_second_test_class_in_a_shared_source_file_is_kept(self):
        self.assertIn("com.example.ui.EncryptedRestoreConfirmationComposeTest", shard.test_classes())
