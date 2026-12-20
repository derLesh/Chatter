// Copied into ~/.gradle/init.d by the CI jobs that save caches.
//
// Gradle cleans its caches when its daemon stops, which never happens on a runner, so every saved
// cache grew by what each commit added. With --no-daemon the cleanup runs at the end of the build
// instead, and ALWAYS makes it run every time rather than once a day.
//
// A build cache entry stays if this build used it or it was written within the last day; anything
// else would never be loaded again. On a runner, "used" means used by this build: Gradle records
// access in caches/journal-1, which comes back with the Gradle home, and for an entry missing
// there it takes the file's own date.
beforeSettings {
    caches {
        cleanup = Cleanup.ALWAYS
        buildCache.setRemoveUnusedEntriesAfterDays(1)
        downloadedResources.setRemoveUnusedEntriesAfterDays(7)
    }
}
