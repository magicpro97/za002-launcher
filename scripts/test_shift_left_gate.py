import unittest
import hashlib
import json

from shift_left_gate import evidence_errors, required_checks, validate_lock, review_errors, mock_errors, base_lineage_errors


class ShiftLeftGateTest(unittest.TestCase):
    def test_docs_only(self):
        self.assertEqual(set(), required_checks(["AGENTS.md", ".agents/skills/x/SKILL.md"]))
        self.assertEqual([], evidence_errors("", set()))
        self.assertEqual([], evidence_errors("Unit: PASS | tests\nBuild: N/A | docs only", set()))

    def test_docs_only_rejects_invalid_supplied_fields(self):
        for body in ("Unit: NOT RUN | pending", "Unit: DEFERRED | later",
                     "Build: DEFERRED | later", "Build: PASS | ", "Performance: invalid",
                     "Driver UX: N/A | docs\nDriver UX: N/A | twice", "Soak:",
                     "Soak: DEFERRED | On-car measure PSS"):
            with self.subTest(body=body):
                self.assertTrue(evidence_errors(body, set()))

    def test_code_comments_cannot_hide_visible_duplicate(self):
        for opening, closing in (("```\n<!--\n```", "```\n-->\n```"), ("    <!--", "    -->")):
            with self.subTest(opening=opening):
                body = f"{self.evidence()}\n{opening}\nUnit: NOT RUN | pending\n{closing}"
                self.assertTrue(evidence_errors(body, {"Unit"}))

    def test_mixed_blocks_preserve_visible_duplicates(self):
        for block in ("<pre>\n~~~\n</pre>\n", "<pre>\n```\n</pre>",
                      "<pre><!--</pre>", "<!-- <pre> --> ", "<!--\n<pre>\n-->",
                      "<pre>x</pre><!-- y --> "):
            with self.subTest(block=block):
                body = f"{self.evidence()}\n{block}Unit: NOT RUN | pending"
                self.assertTrue(evidence_errors(body, {"Unit"}))

    def test_fenced_html_does_not_hide_evidence(self):
        for example in ("<pre>", "<!--"):
            with self.subTest(example=example):
                body = f"```html\n{example}\n```\n{self.evidence()}"
                self.assertEqual([], evidence_errors(body, {"Unit"}))

    def test_space_before_colon_cannot_hide_invalid_unit(self):
        for prefix, required in (("", set()), (self.evidence() + "\n", {"Unit"})):
            with self.subTest(required=required):
                self.assertTrue(evidence_errors(prefix + "Unit : NOT RUN | pending", required))

    def test_pre_is_not_evidence(self):
        body = f'<pre class="example">\n{self.evidence()}\n</pre>'
        self.assertTrue(evidence_errors(body, set(self.lines)))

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

    lines = {
        "Unit": "PASS | JVM tests at revision",
        "Build": "PASS | lint and assembly at revision",
        "Performance": "DEFERRED | On-car compare startup and PSS, file bugs as GitHub issues",
        "Driver UX": "DEFERRED | On-car check parked reverse handoff, file defects as GitHub issues",
        "Soak": "DEFERRED | On-car track ANRs for 10 hours, file bugs as GitHub issues",
    }

    def evidence(self, **changes):
        return "\n".join(f"{label}: {value}" for label, value in (self.lines | changes).items()
                         if value is not None)

    def test_physical_deferral_with_plan_and_issue_followup(self):
        for required in (set(self.lines), {"Unit", "Build"}):
            self.assertEqual([], evidence_errors(self.evidence(), required))

    def test_deferral_requires_visible_plan_and_github_issue_followup(self):
        for label in ("Performance", "Driver UX", "Soak"):
            for detail in ("", "  ", "<!-- hidden -->", "later", "On-car measure PSS",
                           "File bugs as GitHub issues", "On-car: file bugs as GitHub issues"):
                with self.subTest(label=label, detail=detail):
                    body = self.evidence(**{label: f"DEFERRED | {detail}"})
                    self.assertTrue(any(e.startswith(label + ":") for e in evidence_errors(body, set(self.lines))))

    def test_off_car_checks_cannot_defer(self):
        for label in ("Unit", "Build"):
            body = self.evidence(**{label: self.lines["Performance"]})
            self.assertTrue(any(e.startswith(label + ":") for e in evidence_errors(body, set(self.lines))))

    def test_each_status_must_be_unique_complete_and_applicable(self):
        for label in self.lines:
            for value in (None, "PASS |  ", "N/A | unaffected", "NOT RUN | pending",
                          f"PASS | measured\n{label}: DEFERRED | later",
                          f"PASS | measured\n{label}: invalid"):
                with self.subTest(label=label, value=value):
                    errors = evidence_errors(self.evidence(**{label: value}), set(self.lines))
                    self.assertTrue(any(e.startswith(label + ":") for e in errors))
            other = {"Build"} if label == "Unit" else {"Unit"}
            body = self.evidence(**{label: "NOT RUN | pending"})
            self.assertTrue(any(e.startswith(label + ":") for e in evidence_errors(body, other)))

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

    def test_review_and_ui_approval_cannot_defer(self):
        body = self.body(ui=True)
        for invalid in (body.replace("PASS", "DEFERRED"), body.replace(self.path, "DEFERRED")):
            self.assertTrue(review_errors(invalid, [], self.docs, self.base, self.head, self.files()))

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
