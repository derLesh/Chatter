#!/usr/bin/env python3
"""How much CI and check.sh look at, decided by ci-scope.sh.

    python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""

import os
import shutil
import subprocess
import tempfile
import unittest

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'ci-scope.sh').replace(os.sep, '/')
CODE = 'app/src/main/java/me/lesh/chatter/Chat.kt'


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
        clean = {k: v for k, v in os.environ.items() if k not in ('GITHUB_EVENT_NAME', 'GITHUB_OUTPUT', 'BEFORE')}
        bash = shutil.which('bash')
        out = subprocess.run([bash, SCRIPT], cwd=self.repo, env={**clean, **env}, check=True, capture_output=True, text=True).stdout
        return out.split('Scope: ')[1].strip()

    def builds_release(self, **env):
        output = os.path.join(self.repo, 'output')
        self.scope(GITHUB_OUTPUT=output, **env)
        with open(output) as file:
            return 'release=true' in file.read().split()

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
        before = self.git('rev-parse', 'HEAD').strip()
        self.write(CODE, 'val a = 2\n')
        self.commit()
        self.assertEqual(self.scope(GITHUB_EVENT_NAME='push', BEFORE=before), 'all')

    def test_push_builds_a_release_only_for_more_than_code(self):
        before = self.git('rev-parse', 'HEAD').strip()
        self.write(CODE, 'val a = 2\n')
        self.commit()
        self.assertFalse(self.builds_release(GITHUB_EVENT_NAME='push', BEFORE=before))
        self.write('app/build.gradle.kts', '// changed\n')
        self.commit()
        self.assertTrue(self.builds_release(GITHUB_EVENT_NAME='push', BEFORE=before))

    def test_manual_run_builds_a_release(self):
        self.assertTrue(self.builds_release(GITHUB_EVENT_NAME='workflow_dispatch'))


if __name__ == '__main__':
    unittest.main()
