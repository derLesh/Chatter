#!/usr/bin/env python3
"""What each CI job has to check for a pull request, decided by ci-scope.sh.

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


class CiScopeJobsTest(unittest.TestCase):
    def setUp(self):
        self.repo = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.repo, ignore_errors=True)
        self.git('init', '-q', '-b', 'master')
        with open(os.path.join(self.repo, '.gitignore'), 'w') as ignored:
            ignored.write('build/\n')
        self.commit('README.md')

    def git(self, *args):
        name = ['-c', 'user.name=test', '-c', 'user.email=test@example.invalid', '-c', 'core.autocrlf=false']
        return subprocess.run(['git', *name, *args], cwd=self.repo, check=True, capture_output=True, text=True).stdout

    def commit(self, *paths):
        for path in paths:
            file = os.path.join(self.repo, path)
            os.makedirs(os.path.dirname(file), exist_ok=True)
            with open(file, 'a', newline='\n') as out:
                out.write('changed\n')
        self.git('add', '-A')
        self.git('commit', '-q', '-m', 'change')

    def scopes(self, *paths, event='pull_request'):
        before = self.git('rev-parse', 'HEAD').strip()
        self.commit(*paths)
        found = {}
        for job in JOBS:
            env = {**os.environ, 'GITHUB_EVENT_NAME': event, 'GITHUB_JOB': job, 'BEFORE': before,
                   'GITHUB_OUTPUT': os.path.join(self.repo, 'build', 'output').replace(os.sep, '/')}
            os.makedirs(os.path.join(self.repo, 'build'), exist_ok=True)
            out = subprocess.run([shutil.which('bash'), SCRIPT], cwd=self.repo, env=env, check=True, capture_output=True, text=True).stdout
            found[job] = out.split('Scope: ')[1].strip()
        return found

    def assertAll(self, scopes, expected):
        self.assertEqual(scopes, dict.fromkeys(JOBS, expected))

    def test_code_and_its_changelog_entry(self):
        self.assertAll(self.scopes(CODE, 'pending-changelog/entry.txt'), 'changed')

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

    def test_a_push_checks_everything_but_docs(self):
        self.assertAll(self.scopes('.github/workflows/pages.yml', event='push'), 'all')
        self.assertAll(self.scopes('config/detekt/detekt.yml', event='push'), 'all')
        self.assertAll(self.scopes('docs/a.md', event='push'), 'none')

    def test_listed_workflows_exist(self):
        with open(SCRIPT) as file:
            listed = re.search(r'workflows/\(([^)]*)\)', file.read()).group(1).split('|')
        for name in listed:
            self.assertTrue(os.path.isfile(os.path.join(WORKFLOWS, name + '.yml')), name)
        self.assertNotIn('ci', listed)


if __name__ == '__main__':
    unittest.main()
