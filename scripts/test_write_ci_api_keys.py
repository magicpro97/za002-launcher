import contextlib
import io
import pathlib
import stat
import tempfile
import unittest

import write_ci_api_keys as keys

FAKE = {"VIETMAP_APIKEY": "fakeVietmap0123", "GOONG_APIKEY": "fake-goong_45", "TOMTOM_APIKEY": "fakeTomtom67"}


class WriteCiApiKeysTest(unittest.TestCase):
    def run_script(self, env, existing=None):
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder) / "local.properties"
            if existing is not None:
                path.write_text(existing)
            out = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
                code = keys.main(env, path)
            text = path.read_text() if path.exists() else None
            mode = stat.S_IMODE(path.stat().st_mode) if path.exists() else None
            return code, text, out.getvalue(), mode

    def test_every_secret_reaches_the_property_gradle_reads(self):
        code, text, _, mode = self.run_script(FAKE)
        self.assertEqual(0, code)
        self.assertEqual("vietmap.apikey=fakeVietmap0123\ngoong.apikey=fake-goong_45\ntomtom.apikey=fakeTomtom67\n", text)
        self.assertEqual(0o600, mode)

    def test_property_names_match_the_build_script(self):
        gradle = (pathlib.Path(__file__).resolve().parents[1] / "app/build.gradle.kts").read_text()
        for secret, prop in keys.KEYS.items():
            self.assertIn(f'localProps.getProperty("{prop}", "")', gradle)
            self.assertIn(f'"{secret}"', gradle)

    def test_workflow_passes_every_secret(self):
        workflow = (pathlib.Path(__file__).resolve().parents[1] / ".github/workflows/shift-left.yml").read_text()
        for secret in keys.KEYS:
            self.assertEqual(1, workflow.count(f"{secret}: ${{{{ secrets.{secret} }}}}"))
        # A dropped, disabled or late step would silently ship keyless builds with green CI.
        step = "\n        run: python3 scripts/write_ci_api_keys.py\n"
        self.assertEqual(1, workflow.count(step))
        self.assertLess(workflow.index(step), workflow.index("./gradlew"))

    def test_missing_secrets_give_a_keyless_build(self):
        # Fork PRs and unset secrets arrive as empty strings, or not at all.
        for env in ({}, dict.fromkeys(FAKE, ""), dict.fromkeys(FAKE, " \n")):
            code, text, out, _ = self.run_script(env)
            self.assertEqual(0, code)
            self.assertEqual("vietmap.apikey=\ngoong.apikey=\ntomtom.apikey=\n", text)
            self.assertIn("VIETMAP_APIKEY: not set", out)

    def test_pasted_whitespace_is_trimmed(self):
        _, text, _, _ = self.run_script({"TOMTOM_APIKEY": "  fakeTomtom67\r\n"})
        self.assertIn("tomtom.apikey=fakeTomtom67\n", text)

    def test_malformed_secret_fails_before_writing(self):
        for bad in ('fa"ke', "fa\\ke", "fake\nsdk.dir=/tmp", "fa ke", "fa$ke", "khoá"):
            code, text, out, _ = self.run_script({**FAKE, "GOONG_APIKEY": bad})
            self.assertEqual(1, code)
            self.assertIsNone(text)
            self.assertIn("GOONG_APIKEY", out)

    def test_output_never_contains_a_value(self):
        for env in (FAKE, {**FAKE, "GOONG_APIKEY": 'fake"bad'}):
            out = self.run_script(env)[2]
            for value in env.values():
                self.assertNotIn(value, out)

    def test_existing_developer_file_is_kept(self):
        code, text, _, _ = self.run_script(FAKE, existing="sdk.dir=/opt/sdk\n")
        self.assertEqual(1, code)
        self.assertEqual("sdk.dir=/opt/sdk\n", text)


if __name__ == "__main__":
    unittest.main()
