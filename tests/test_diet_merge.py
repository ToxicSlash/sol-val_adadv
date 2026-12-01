import unittest
from tools.merge_diet_defaults import merge

class DietMergeTests(unittest.TestCase):
    def test_preserves_overrides_and_settings(self):
        before = {"custom": True, "foods": [{"id":"apple", "diet":"combat", "points":6, "custom":42}]}
        defaults = {"foods":[{"id":"minecraft:apple","diet":"adventuring","points":1},{"id":"minecraft:carrot","diet":"mining","points":1}]}
        result, added = merge(before, defaults)
        self.assertEqual(result["foods"][0], before["foods"][0])
        self.assertTrue(result["custom"])
        self.assertEqual(len(added), 1)
        self.assertEqual(len(before["foods"]), 1)
        self.assertEqual(merge(result, defaults)[1], [])
        self.assertEqual(merge(before, defaults, {"aether"})[1], [])
    def test_invalid_defaults_fail(self):
        for entries in ([{"id":"minecraft:apple","diet":"unknown","points":1}], [{"id":"minecraft:apple","diet":"combat","points":0}], [{"id":"apple","diet":"combat","points":1},{"id":"minecraft:apple","diet":"combat","points":1}]):
            with self.assertRaises(ValueError):
                merge({"foods":[]},{"foods":entries})
    def test_invalid_existing_fails(self):
        with self.assertRaises(ValueError):
            merge({"foods":[None]},{"foods":[]})

if __name__ == "__main__":
    unittest.main()
