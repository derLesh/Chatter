#!/usr/bin/env python3
"""How much CI and check.sh look at, decided by ci-scope.sh.

    python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""

import os
import re
import shutil
import subprocess
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, 'ci-scope.sh').replace(os.sep, '/')
WORKFLOWS = os.path.join(HERE, '..', 'workflows')
CODE = 'app/src/main/java/me/lesh/chatter/Chat.kt'
JOBS = ('scope', 'checks', 'tests', 'lint', 'release-build')


class CiScopeTest(unittest.TestCase):
    def setUp(self):
        self.repo = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.repo, ignore_errors=True)
        self.git('init', '-q', '-b', 'master')
        self.write(CODE, 'val a = 1\n')
        self.write('app/build.gradle.kts', '// build\n')
        self.write('README.md', 'Chatter\n')
        self.write('.gitignore', 'build/\n')
        self.commit()
        self.git('update-ref', 'refs/remotes/origin/master', 'HEAD')

    def git(self, *args):
        name = ['-c', 'user.name=test', '-c', 'user.email=test@example.invalid', '-c', 'core.autocrlf=false']
        return subprocess.run(['git', *name, *args], cwd=self.repo, check=True, capture_output=True, text=True).stdout

    def write(self, path, text):
        file = os.path.join(self.repo, path)
        os.makedirs(os.path.dirname(file), exist_ok=True)
        with open(file, 'w', newline='\n') as out:
            out.write(text)

    def commit(self):
        self.git('add', '-A')
        self.git('commit', '-q', '-m', 'change')

    def scope(self, **env):
        clean = {k: v for k, v in os.environ.items() if k not in ('GITHUB_EVENT_NAME', 'GITHUB_JOB', 'GITHUB_OUTPUT', 'BEFORE')}
        bash = shutil.which('bash')
        out = subprocess.run([bash, SCRIPT], cwd=self.repo, env={**clean, **env}, check=True, capture_output=True, text=True).stdout
        return out.split('Scope: ')[1].strip()

    def scopes(self, *paths, event='pull_request'):
        before = self.git('rev-parse', 'HEAD').strip()
        for path in paths:
            self.write(path, 'changed\n')
        self.commit()
        return {job: self.scope(GITHUB_EVENT_NAME=event, GITHUB_JOB=job, BEFORE=before) for job in JOBS}

    def assertAll(self, scopes, expected):
        self.assertEqual(scopes, dict.fromkeys(JOBS, expected))

    def changed(self):
        with open(os.path.join(self.repo, 'build/changed-files.txt')) as file:
            return file.read().split()

    def test_local_counts_committed_edited_and_new_files(self):
        self.write('app/src/main/java/me/lesh/chatter/Committed.kt', 'val b = 1\n')
        self.commit()
        self.write(CODE, 'val a = 2\n')
        self.write('app/src/main/res/values/new.xml', '<string name="fresh">Hi</string>\n')
        self.assertEqual(self.scope(), 'changed')
        self.assertEqual(
            self.changed(),
            [CODE, 'app/src/main/java/me/lesh/chatter/Committed.kt', 'app/src/main/res/values/new.xml'],
        )
        with open(os.path.join(self.repo, 'build/changed-lines.diff')) as file:
            self.assertIn('+<string name="fresh">Hi</string>', file.read())

    def test_local_leaves_the_staged_files_alone(self):
        self.write(CODE, 'val a = 2\n')
        self.scope()
        self.assertEqual(self.git('diff', '--cached', '--name-only'), '')

    def test_local_build_file_checks_everything(self):
        self.write('app/build.gradle.kts', '// changed\n')
        self.assertEqual(self.scope(), 'all')

    def test_local_docs_check_nothing(self):
        self.write('README.md', 'Chatter!\n')
        self.assertEqual(self.scope(), 'none')

    def test_local_ignores_what_only_master_changed(self):
        self.git('checkout', '-q', '-b', 'feature')
        self.write(CODE, 'val a = 2\n')
        self.commit()
        self.git('checkout', '-q', 'master')
        self.write('app/build.gradle.kts', '// changed\n')
        self.commit()
        self.git('update-ref', 'refs/remotes/origin/master', 'HEAD')
        self.git('checkout', '-q', 'feature')
        self.assertEqual(self.scope(), 'changed')

    def test_pull_request_counts_from_the_first_parent(self):
        self.write(CODE, 'val a = 2\n')
        self.commit()
        self.assertEqual(self.scope(GITHUB_EVENT_NAME='pull_request'), 'changed')

    def test_push_checks_everything(self):
        self.assertAll(self.scopes(CODE, event='push'), 'all')
        self.assertAll(self.scopes('.github/workflows/pages.yml', event='push'), 'all')
        self.assertAll(self.scopes('config/detekt/detekt.yml', event='push'), 'all')
        self.assertAll(self.scopes('docs/a.md', event='push'), 'none')

    def test_build_files_manifest_and_r8_rules_check_everything(self):
        for path in ('app/build.gradle.kts', 'gradle/libs.versions.toml', 'app/src/main/AndroidManifest.xml', 'app/proguard-rules.pro'):
            with self.subTest(path):
                self.assertAll(self.scopes(CODE, path), 'all')

    def test_what_ci_runs_checks_everything(self):
        for path in ('.github/workflows/ci.yml', '.github/actions/gradle-restore/action.yml', '.github/scripts/ci-scope.sh', '.github/gradle/gradle.properties'):
            with self.subTest(path):
                self.assertAll(self.scopes(path), 'all')

    def test_detekt_settings_only_matter_to_detekt(self):
        scopes = self.scopes(CODE, 'config/detekt/baseline-debug.xml')
        self.assertEqual(scopes, {'scope': 'changed', 'checks': 'all', 'tests': 'all', 'lint': 'changed', 'release-build': 'changed'})

    def test_lint_script_only_matters_to_lint(self):
        scopes = self.scopes(CODE, 'app/lint-changed.gradle.kts')
        self.assertEqual(scopes, {'scope': 'changed', 'checks': 'all', 'tests': 'changed', 'lint': 'all', 'release-build': 'changed'})

    def test_both_settings_leave_out_only_the_release_build(self):
        scopes = self.scopes('config/detekt/detekt.yml', 'app/lint-changed.gradle.kts')
        self.assertEqual((scopes['tests'], scopes['lint'], scopes['scope']), ('all', 'all', 'changed'))

    def test_other_workflows_need_no_gradle(self):
        self.assertAll(self.scopes('.github/workflows/pages.yml', '.github/dependabot.yml', 'docs/a.md'), 'none')

    def test_other_workflows_next_to_code(self):
        self.assertAll(self.scopes('.github/workflows/pages.yml', CODE), 'changed')

    def test_an_unknown_workflow_checks_everything(self):
        self.assertAll(self.scopes('.github/workflows/new.yml'), 'all')

    def test_listed_workflows_exist(self):
        with open(SCRIPT) as file:
            listed = re.search(r'workflows/\(([^)]*)\)', file.read()).group(1).split('|')
        for name in listed:
            self.assertTrue(os.path.isfile(os.path.join(WORKFLOWS, name + '.yml')), name)
        self.assertNotIn('ci', listed)


if __name__ == '__main__':
    unittest.main()
