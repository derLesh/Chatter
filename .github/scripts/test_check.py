#!/usr/bin/env python3
"""That checks started side by side run one after the other, with a stand-in for Gradle.

    python3 -m unittest discover -s .github/scripts -p 'test_*.py'
"""

import os
import shutil
import subprocess
import tempfile
import unittest

SCRIPTS = os.path.dirname(os.path.abspath(__file__))

GRADLE = """#!/usr/bin/env bash
echo start >> "$LOG"
sleep 1
echo end >> "$LOG"
exit "${RESULT:-0}"
"""


class CheckTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp().replace(os.sep, '/')
        self.addCleanup(shutil.rmtree, self.dir, ignore_errors=True)
        os.makedirs(f'{self.dir}/repo/.github/scripts')
        shutil.copy(os.path.join(SCRIPTS, 'check.sh'), f'{self.dir}/repo/.github/scripts/')
        with open(f'{self.dir}/repo/gradlew', 'w', newline='\n') as out:
            out.write(GRADLE)
        os.chmod(f'{self.dir}/repo/gradlew', 0o755)
        self.lock = f'{self.dir}/home/chatter-check.lock'

    def start(self, **env):
        env = {**os.environ, 'GRADLE_USER_HOME': f'{self.dir}/home', 'LOG': f'{self.dir}/log', **env}
        return subprocess.Popen(
            [shutil.which('bash'), f'{self.dir}/repo/.github/scripts/check.sh', '--all'],
            env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
        )

    def log(self):
        with open(f'{self.dir}/log') as file:
            return file.read().split()

    def test_checks_take_turns(self):
        checks = [self.start() for _ in range(3)]
        outputs = [check.communicate(timeout=60)[0] for check in checks]
        self.assertEqual([check.returncode for check in checks], [0, 0, 0], outputs)
        self.assertEqual(self.log(), ['start', 'end'] * 3)
        self.assertFalse(os.path.exists(self.lock))

    def test_a_failed_check_fails_and_lets_the_next_one_run(self):
        check = self.start(RESULT='1')
        check.communicate(timeout=60)
        self.assertEqual(check.returncode, 1)
        self.assertFalse(os.path.exists(self.lock))

    def hold(self, number):
        os.makedirs(self.lock)
        with open(f'{self.lock}/{number}', 'w') as file:
            file.write('/another/worktree')

    def test_a_killed_check_does_not_block(self):
        self.hold(999999999)
        check = self.start()
        check.communicate(timeout=60)
        self.assertEqual(check.returncode, 0)

    def test_an_old_lock_does_not_block(self):
        for holder in ('1', None):
            with self.subTest(holder=holder):
                self.hold(holder) if holder else os.makedirs(self.lock)
                os.utime(self.lock, (0, 0))
                check = self.start()
                check.communicate(timeout=60)
                self.assertEqual(check.returncode, 0)

    def test_a_lock_taken_over_meanwhile_stays(self):
        # Between finding that the holder is gone and clearing its lock, the next check takes it.
        self.hold(999999999)
        with open(f'{self.dir}/env', 'w', newline='\n') as file:
            file.write(
                'kill() {\n'
                '  [ "$2" = 999999999 ] || return 0\n'
                '  rm "$lock/$2"; rmdir "$lock"; mkdir "$lock"; echo /third/worktree > "$lock/next"; return 1\n'
                '}\n'
            )
        check = self.start(BASH_ENV=f'{self.dir}/env')
        self.assertEqual(check.stdout.readline(), 'Waiting for the check in /third/worktree\n')
        self.assertFalse(os.path.exists(f'{self.dir}/log'))
        shutil.rmtree(self.lock)
        check.communicate(timeout=60)
        self.assertEqual(self.log(), ['start', 'end'])


if __name__ == '__main__':
    unittest.main()
