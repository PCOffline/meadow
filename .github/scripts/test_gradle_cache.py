"""Only Warm caches saves the Gradle cache. The first job on main to save a key wins, so a job that
builds less would leave out what the pull requests' jobs then download."""

import pathlib
import re
import unittest

WORKFLOWS = pathlib.Path(__file__).parent.parent / "workflows"
SAVES = "warm-caches.yml"


def gradle_steps(text):
    """The text of each step that sets up Gradle."""
    return [step for step in re.split(r"(?m)^\s*- (?=\w+:)", text) if "gradle/actions/setup-gradle@" in step]


class GradleCacheTest(unittest.TestCase):
    def test_only_warm_caches_saves(self):
        found = 0
        for path in sorted(WORKFLOWS.glob("*.yml")):
            for step in gradle_steps(path.read_text()):
                found += 1
                with self.subTest(path.name):
                    self.assertEqual("cache-read-only: true" not in step, path.name == SAVES)
        self.assertGreater(found, 1)


if __name__ == "__main__":
    unittest.main()
