# Screenshot tests

The previews in `app/src/screenshotTest` render on the computer in seconds, the way Android Studio
draws them: a look at a layout between edits without the phone. The phone still has the last word.

```sh
./gradlew :app:updateDebugScreenshotTestDefaultTestSuite   # render into app/src/screenshotTestDefaultDebug/reference/
./gradlew :app:testDebugScreenshotTestDefaultTestSuite     # compare with those, report in app/build/reports/tests/
```

Rendering all of them takes several times as long as rendering a few. Between edits name the previews
you are working on, by their file or function:

```sh
./gradlew :app:updateDebugScreenshotTestDefaultTestSuite --tests '*ChatSearch*'
```

The other pictures stay as they are. The name also works for comparing.

To see what an edit changes, render the references before it and compare after it. The pictures
stay on the computer: `.gitignore` keeps them out of the repository, and CI does not compare them.

A screen that takes plain values rather than the `MainViewModel` gets a preview there when its look
changes.
