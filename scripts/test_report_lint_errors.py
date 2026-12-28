import unittest
from report_lint_errors import lint_locations


class TestLintDiagnostics(unittest.TestCase):
    def test_only_bounded_source_location_issue_and_permission_names(self):
        lines = [
            "/home/runner/project/app/src/main/java/example/A.kt:12: Error: Missing android.permission.READ_PHONE_STATE [MissingPermission]",
            "/home/runner/project/app/src/main/java/example/B.kt:99: Error: secret-token=abc [WrongConstant]",
            "/home/runner/project/app/src/main/java/example/C.kt:5: Warning: private-address [Other]",
            "/tmp/secret-private-path:91: Error: sensitive [MissingPermission]",
        ]
        out = list(lint_locations(lines))
        self.assertEqual(out, [
            "app/src/main/java/example/A.kt:12 MissingPermission android.permission.READ_PHONE_STATE",
            "app/src/main/java/example/B.kt:99 WrongConstant",
        ])
        self.assertNotIn("secret", "\n".join(out))
        self.assertEqual(len(list(lint_locations(lines[:1] * 150))), 30)
