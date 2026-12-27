import unittest
import hashlib
import json

from shift_left_gate import evidence_errors, required_checks, validate_lock, review_errors, mock_errors, base_lineage_errors


class ShiftLeftGateTest(unittest.TestCase):
    def test_docs_only(self):
        self.assertEqual(set(), required_checks(["AGENTS.md", ".agents/skills/x/SKILL.md"]))
        self.assertEqual([], evidence_errors("", set()))

    def test_ui_requires_performance_and_driver_ux(self):
        self.assertEqual({"Unit", "Build", "Performance", "Driver UX"},
                         required_checks(["app/src/main/java/example/ui/HomeScreen.kt"]))

    def test_android_workflow_change_requires_its_own_ci(self):
        self.assertEqual({"Unit", "Build"}, required_checks([".github/workflows/shift-left.yml"]))
        self.assertEqual(set(), required_checks([".github/pull_request_template.md"]))

    def test_android_test_only_requires_android_job(self):
        self.assertEqual({"Unit", "Build"}, required_checks(["app/src/test/java/x/ResourceManagerTest.kt"]))
        self.assertEqual({"Unit", "Build"}, required_checks(["app/src/androidTest/java/x/Test.kt"]))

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


class ReviewLoopTest(unittest.TestCase):
    base = "a" * 40
    head = "b" * 40
    docs = ["docs/engineering/change.md"]
    path = "docs/mockups/home/approval.json"
    artifact = "docs/mockups/home/mock.png"

    def body(self, ui=False, reviewer="reviewer-2", reviewed=None):
        return (f"Implementer: worker-1\nCross-review: PASS | {reviewed or self.head} | {reviewer} | run-42: no findings\n"
                f"UI change: {'YES | new home layout' if ui else 'NO | no visible change'}\n"
                f"Mock approval: {self.path if ui else 'N/A'}")

    def files(self, change_artifact=False, missing_base=False):
        png = b"mock bytes"
        record = json.dumps({"mock_path": self.artifact, "mock_sha256": hashlib.sha256(png).hexdigest(),
                             "approved_by": "owner", "approved_at": "2026-12-27T18:00:00Z",
                             "approval_reference": "owner-approval-1", "scope": "home"}).encode()
        def read(rev, path):
            if missing_base and rev == self.base:
                return None
            if path == self.path:
                return record
            if path == self.artifact:
                return b"changed" if change_artifact and rev == self.head else png
            return None
        return read

    def test_non_ui_requires_independent_review_and_updated_docs(self):
        self.assertEqual([], review_errors(self.body(), ["scripts/foo.py"], self.docs, self.base, self.head))
        self.assertTrue(review_errors(self.body(), ["scripts/foo.py"], [], self.base, self.head))
        self.assertTrue(review_errors(self.body(reviewer="WORKER-1"), [], self.docs, self.base, self.head))

    def test_stale_review_and_hidden_evidence_fail(self):
        self.assertTrue(review_errors(self.body(reviewed=self.base), [], self.docs, self.base, self.head))
        self.assertTrue(review_errors("<!--" + self.body() + "-->", [], self.docs, self.base, self.head))
        self.assertTrue(review_errors("```\n" + self.body() + "\n```", [], self.docs, self.base, self.head))

    def test_hidden_fields_in_other_markdown_forms_fail(self):
        for hidden in ("<!-- unclosed\n" + self.body(),
                       "\n".join("    " + line for line in self.body().splitlines()),
                       "````\n```\n" + self.body() + "\n````",
                       "~~~\n" + self.body()):
            self.assertTrue(review_errors(hidden, [], self.docs, self.base, self.head))

    def test_base_advance_requires_fresh_review(self):
        self.assertEqual([], base_lineage_errors(self.base, self.base))
        self.assertTrue(base_lineage_errors("c" * 40, self.base))

    def test_ui_path_cannot_claim_non_ui(self):
        path = "app/src/main/java/x/ui/HomeScreen.kt"
        self.assertTrue(review_errors(self.body(), [path], self.docs, self.base, self.head))

    def test_approved_mock_must_already_exist_and_be_unchanged(self):
        path = "app/src/main/java/x/ui/HomeScreen.kt"
        self.assertEqual([], review_errors(self.body(ui=True), [path], self.docs, self.base, self.head, self.files()))
        self.assertTrue(review_errors(self.body(ui=True), [path], self.docs, self.base, self.head, self.files(missing_base=True)))
        self.assertTrue(review_errors(self.body(ui=True), [path], self.docs, self.base, self.head, self.files(change_artifact=True)))

    def test_mock_path_cannot_escape(self):
        self.assertTrue(mock_errors("docs/mockups/../approval.json", self.base, self.head, self.files()))


if __name__ == "__main__":
    unittest.main()
