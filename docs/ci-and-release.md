# CI, dependencies and releases

What runs on GitHub, how the build checks what it downloads, and how a release and a nightly come
about. Read it before changing anything in `.github/`, adding or updating a dependency, or
releasing.

## CI

`.github/workflows/ci.yml` runs on every push and pull request. Its jobs start side by side:

| Job | On a pull request | On master |
| --- | --- | --- |
| `Checks` | the Gradle wrapper, the workflow scripts, formatting, changelog entries | the same and the commit messages |
| `Unit tests` | all unit tests, detekt on the changed files | all unit tests, detekt on everything |
| `Lint` | the changed files, all resources; unused resources when the change can cause one | `lintRelease` on everything |
| `Release build` | left out | a release bundle it throws away |

Each job asks `.github/scripts/ci-scope.sh` how much to check; `Scope` asks for the release build,
which has to know before it starts. A pull request that touches the build, the manifest, the R8
rules or what CI itself runs is checked like master, release build included. The settings of detekt and
`lint-changed.gradle.kts` only do that to the job that uses them. One that only touches Markdown or
`docs/` skips everything that needs Gradle and still counts as green, and so does such a push. For a
pull request the same goes for the other workflows and what else in `.github/` CI never reads. A new
workflow counts as read until `ci-scope.sh` lists it.

**Why pull requests check less.** Lint and detekt go through the source files one by one, mostly on a
single core, and that took longer than everything else. R8 cannot be shortened at all, but over 300
runs it only ever failed on new dependencies. The AppFunctions compiler is left out as well unless a
file with AppFunctions changed, since master's output is still there. What a pull request can miss is
a finding in a file it did not touch, and a release build that app code alone breaks. Both turn
master red after the merge, and neither a nightly nor a release is built from a commit CI did not
pass.

**Lint on some files** is `:app:lintChanged` in `app/lint-changed.gradle.kts`, since the Android
Gradle plugin cannot do it. `.github/scripts/check.sh` runs it on the computer, with detekt on the same
files and all unit tests. It asks `ci-scope.sh` too, so it checks what CI will check, except for the
release build. `check.sh --all` checks everything, as on master.

Lint is part of the gate, so a new lint error fails the branch. Release builds skip lint's own
cut-down check (`checkReleaseBuilds`), since CI runs the full one and a release only builds a commit
CI passed.

CI checks every new commit's subject on master and that a `feat`, `fix` or `perf` commit brings
its file in `pending-changelog/`. Since master takes pushes directly, that check comes after the
push. Dependabot and the workflows that commit write subjects in the same form as everyone else.

Pull requests are squash-merged, the only merge the repository allows: the title becomes the
subject, GitHub adds ` (#123)`, and the body stays empty. CI leaves the commits on a pull request
branch alone and checks the title and the entry instead.

### Formatting and detekt

```sh
./gradlew spotlessApply    # format the Kotlin and .gradle.kts files that changed since master
./gradlew spotlessCheck    # fail when one of them is not formatted
./gradlew detekt           # look for problems in the debug build and the unit tests
./gradlew detektBaseline   # accept every finding there is now
```

- **Spotless runs ktlint**, set up in `.editorconfig`. It only looks at files that differ from where
  the branch left `origin/master`, and formats those as a whole, so the first change to an old file
  can bring formatting along. Fetch `origin` when it cannot find `origin/master`. After a push to
  master, CI passes the commit before it as `-PratchetFrom`.
- **detekt looks for problems**, not for formatting. `config/detekt/detekt.yml` says what differs
  from its defaults, and the baselines next to it hold what was there before. Fix a new finding or
  suppress it at the spot with the reason; write the baseline again only when a rule or the version
  changes.
- **Some versions belong together.** Spotless 8.12 loads ktlint 1 only. detekt has no stable version
  for this Gradle and AGP, so an alpha is in use. It does not know the `serializer()` functions the
  compiler generates and reports them as "compiler errors", which is harmless.

### Caches

Each job has two, restored by `.github/actions/gradle-restore` and saved by `gradle-save`:

- **The Gradle home**, `gradle-home-<job>`: dependencies and the wrapper. A changed build file starts
  from the last one and downloads only what is new.
- **The last build**, `gradle-build-<job>`: `app/build` and `.gradle` as master left them, for the
  jobs pull requests run. Gradle then compiles only what changed and skips configuring, which
  together took over a minute.

A repository gets 10 GB, and GitHub deletes the least recently used ones beyond that, so:

- **Only master saves**, and only master's can be read by every pull request.
- **Master never starts from its last build.** It compiles everything, so a mistake of an incremental
  build cannot live on in the cache.
- **One of each.** The `Prune caches` job deletes all but the newest per job and kind.
- **One Gradle version.** Saving a Gradle home drops what other versions left in it.

**Keep the configuration cache reusable.** Gradle throws it away when anything it read while
configuring has changed, and a pull request changes sources, `pending-changelog/` and the git history.
A build script may read those only inside a task. To check, run a command twice with a changelog entry
added in between; the second time has to say "Reusing configuration cache". Spotless reads the git
history, so it has a Gradle call of its own.

Each job on master writes the size of its caches into the run's summary.
`.github/gradle/gradle.properties` holds Gradle's settings for CI, the nightly and the release.

## Pull request titles and labels

`.github/workflows/pr-title.yml` checks the title on `pull_request`, and that a `feat`, `fix` or
`perf` pull request adds a file to `pending-changelog/`. It reads only the history it checks out,
with a token that can read and nothing more.
`.github/workflows/labeler.yml` needs to write, also for pull requests from forks, so it starts
after the title check through `workflow_run`. That always runs the file on master: a change to it
shows only after the merge. It must never check out or run anything from the pull request.

Neither uses `pull_request_target`:
[GitHub blocks it in public repositories](https://docs.github.com/en/actions/reference/security/securely-using-pull_request_target#default-policy-for-pull_request_target)
unless an Actions policy allows it, and a blocked run only says `startup_failure`.

## Code scanning

`.github/workflows/codeql.yml` replaces GitHub's default setup, which built every variant and wrote
2.4 GB of cache per commit. It compiles only the debug variant (which holds all of `src/main` and
`src/debug/DevLogin.kt`, while release differs only by an empty stub), and reads CI's dependency
cache without writing one. On master pushes it scans only the languages whose files changed since the
last run that finished, since a push cancels the run before it, and once a week it scans both; a pull
request scans only the workflows, and only when it changes one. Default setup must stay off
(Settings → Code security), or GitHub refuses the results.

## Pinned actions

Every action in the workflows is named by a commit, not by a tag, with the version in a comment
next to it. A tag can be moved by whoever controls the action, and the release job hands actions
the upload key and the Play credentials. Dependabot (`.github/dependabot.yml`) opens a pull request
when one of them has a new version; read what changed before merging it, and pin a new action the
same way.

## Dependencies and their checksums

The build checks what it downloads. `gradle/wrapper/gradle-wrapper.properties` carries the
checksum of the Gradle distribution, CI compares `gradle-wrapper.jar` with the ones Gradle
publishes, and `gradle/verification-metadata.xml` holds the SHA-256 of every plugin and library.
A new or updated dependency fails the build until its checksum is in there:

```sh
mkdir -p build && : > build/empty.txt
./gradlew --write-verification-metadata sha256 :spotlessCheck :app:processDebugResources :app:kspDebugKotlin :app:detektDebug -x :app:compileDebugKotlin -PchangedFiles=build/empty.txt
```

Gradle resolves every regular configuration across `:app` and `:baselineprofile` on its own; those
four tasks only pull in the lazy tool classpaths (ktlint, aapt2, KSP and detekt) without compiling
Kotlin, running R8 or rendering screenshots. Read what it adds before committing it — a checksum
that changed for a version that did not is exactly what the file is there to catch. The release job
builds without a Gradle cache from earlier runs, so nothing another run wrote ends up in a signed
build.

Dependabot updates the libraries and Gradle plugins in `gradle/libs.versions.toml` once a week,
grouped so that what is released together arrives together: Compose with its BOM, Kotlin with its
plugins, the Android Gradle plugin, the other AndroidX libraries, and every other minor or patch
update in one. Such a pull request would fail on the missing checksums, so
`.github/workflows/dependabot-checksums.yml` runs the command above on it, adds the file and starts
CI again.

It only ever adds checksums: `.github/scripts/check-verification-metadata.py` reads both files and
lets through nothing but a SHA-256 for an artifact that was not listed before. A changed or extra
checksum, a removed entry or anything new in `<configuration>` stops it and leaves it to you; its
rules are tested in `.github/scripts/test_check_verification_metadata.py`. It pushes to
Dependabot's branch, after which Dependabot no longer rebases it on its own — comment
`@dependabot recreate` to start the pull request over.

## The release

`.github/workflows/release.yml` is started by hand from the Actions tab. Nobody picks a version
there — it runs `releaseVersion`, so the pending entries decide it. It then builds and signs both
the APK and the Play bundle, pushes the release commit and the `v<version>` tag, and publishes a
GitHub release carrying that version's changelog section, grouped by level in English, the APK and
its SHA-256. GitHub attests the APK and the bundle as built by that run. Both
the release and the nightly stop when the APK is not signed with the certificate whose SHA-256 is in
their workflow; a new key means changing it there.

Building and signing come before the push, so a failed one leaves the repository untouched, and
`dry_run` does everything except push and publish — and is the only run allowed off `master`.

It is six jobs:

- **`preflight`** checks everything that could be wrong before anything is built: every missing
  secret at once, that the keystore opens, holds the alias and that `KEY_PASSWORD` unlocks the key,
  that CI passed and that there is something to release. The release does not test again: it asks
  for a green CI run of the newest commit that changed more than Markdown, `docs/`,
  `version.properties` and `pending-changelog/`. The release commit touches only those, and CI never
  runs for it: a push with the workflow token starts no workflow.
- **`build`** checks that the tag is free and that the versionCode is above the one the last tag
  released. It makes the APK, the notes and the release commit, and **`bundle`** the Play bundle,
  side by side. Both run Gradle with `-Punsigned` and no key, and both fold the changelog.
- **`sign`** is the only job that signs. Only it and `preflight` get the signing secrets, and neither
  runs Gradle: `apksigner` and `jarsigner` from the runner's SDK sign what `build` and `bundle` made,
  so no plugin or library can ever reach the key. It stops when they folded the changelog
  differently, which only midnight can cause.
- **`publish`** pushes and creates the GitHub release. It stops when the release commit touches more
  than the version and the changelog. When creating the release fails after the push, re-run that
  job alone: it finds the tag on top of the build's commit, skips the push and publishes. A release
  an earlier attempt already created only gets its files again and is published if it was still a
  draft.
- **`play`** uploads the bundle to the track the `play_track` input names, after the release is
  out; `none`, the default, uploads nowhere. When Play refuses it, re-run that job alone instead
  of releasing again.

## Nightly

`.github/workflows/nightly.yml` builds Chatter Nightly from master every night: the newest commit
CI passed for that the last nightly did not have, checked the way the release checks it. A red or
missing CI run on the newest commit only means an older one is built, and a run still going is
waited for; with nothing green since the last nightly it builds nothing and stays green. Starting
it by hand builds even when master has not moved.

Nightly is a release build made with `-Pnightly=<hash>`: its own app (`me.lesh.chatter.nightly`),
signed with a key of its own in a job without Gradle, the way the release is, only on GitHub. Its
versionCode is the number of commits on master, because Android refuses an update to a lower one;
the hash is in the version name, `0.9.0-nightly+6d134cb`.

There is one release, tagged `nightly`, which every run deletes and creates again on the new
commit, as a pre-release so the update check never sees it. Release tags are `v*` for that reason;
anything reading the last release asks for `--match 'v*'`. Its notes list only `feat`, `fix`, `perf`
and `revert` commits, and any with a `!`.

## Reading a crash report

R8 shortens the names in a release and a nightly, so a stack trace needs the mapping of exactly that
build. It is an artifact of the run that built it, `chatter-<version>-mapping` or
`chatter-nightly-<hash>-mapping`, and GitHub deletes it after 90 days. Up to 0.20.0 it is a file on
the release. Android's `retrace` reads the trace with it:

```sh
gh run download <run> -n chatter-<version>-mapping
"$ANDROID_HOME/cmdline-tools/latest/bin/retrace" mapping.txt trace.txt
```

## Secrets

What the workflows read from Settings → Secrets and variables → Actions. The four keystore secrets
are not repository secrets: they live in the `release` and `nightly` environments (Settings →
Environments), under the same names, each with its own key, and both environments only let
`master` in.

| Secret | What it is | Missing |
| --- | --- | --- |
| `TWITCH_CLIENT_ID` | what `local.properties` holds on a dev machine | the release stops, rather than ship an APK that cannot log in |
| `KEYSTORE_BASE64` | the keystore of that environment, as `base64 -w0 chatter-release.jks` | the release stops; only a `dry_run` signs with a throwaway key instead |
| `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` | how to open that keystore | same |
| `PLAY_SERVICE_ACCOUNT_JSON` | the service account allowed to release to Play, as a repository secret | only needed for a `play_track` other than `none`, which stops without it |

## Play Console

`docs/play-store/` holds what the Play Console needs — the data safety answers, the foreground
service justification and the listing text. It is in `.gitignore` and lives only on the
maintainer's machine, so a fresh clone does not have it.
