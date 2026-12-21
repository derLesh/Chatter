# Screenshot tests

The previews in `app/src/screenshotTest` render on the computer in seconds, the way Android Studio
draws them: a look at a layout between edits without the phone. The phone still has the last word.

```sh
./gradlew :app:updateDebugScreenshotTestDefaultTestSuite   # render into app/src/screenshotTestDefaultDebug/reference/
./gradlew :app:testDebugScreenshotTestDefaultTestSuite     # compare with those, report in app/build/reports/tests/
```

To see what an edit changes, render the references before it and compare after it. The pictures
stay on the computer: `.gitignore` keeps them out of the repository, and CI does not compare them.

A screen that takes plain values rather than the `MainViewModel` gets a preview there when its look
changes.
