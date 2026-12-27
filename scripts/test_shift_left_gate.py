import unittest

from shift_left_gate import evidence_errors, required_checks, validate_lock


class ShiftLeftGateTest(unittest.TestCase):
    def test_docs_only(self):
        self.assertEqual(set(), required_checks(["AGENTS.md", ".agents/skills/x/SKILL.md"]))
        self.assertEqual([], evidence_errors("", set()))

    def test_ui_requires_performance_and_driver_ux(self):
        self.assertEqual({"Unit", "Build", "Performance", "Driver UX"},
                         required_checks(["app/src/main/java/example/ui/HomeScreen.kt"]))

    def test_resource_change_requires_soak(self):
        for path in ("app/src/main/java/example/ResourceManager.kt",
                     "app/src/main/java/example/detect/ScreenCaptureService.kt",
                     "app/src/main/java/example/data/driving/DrivingLock.kt",
                     "app/src/main/AndroidManifest.xml", "gradle/libs.versions.toml"):
            self.assertIn("Soak", required_checks([path]))

    def test_blank_comments_duplicates_and_hold_fail(self):
        checks = {"Unit"}
        self.assertTrue(evidence_errors("<!-- Unit: PASS | hidden -->", checks))
        self.assertTrue(evidence_errors("Unit: PASS | ", checks))
        self.assertTrue(evidence_errors("Unit: PASS | ok\nUnit: PASS | twice", checks))
        self.assertTrue(any("HOLD" in x for x in evidence_errors("Unit: NOT RUN | no SDK", checks)))

    def test_status_contract(self):
        body = ("Unit: PASS | test at revision\nBuild: PASS | build at revision\n"
                "Performance: PASS | measured\nDriver UX: PASS | observed\n"
                "Soak: N/A | not a high-risk change")
        self.assertEqual([], evidence_errors(body, {"Unit", "Build", "Performance", "Driver UX"}))
        self.assertTrue(evidence_errors(body, {"Soak"}))

    def test_lock(self):
        self.assertEqual([], validate_lock())


if __name__ == "__main__":
    unittest.main()
