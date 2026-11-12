# Downloads that Android lets run: a plan

Status: step 3 (the shared download body) is built; the rest waits for
the phone spike below. PLAN.md 7.5 says downloads run in a WorkManager
foreground worker; this replaces that on Android 14+.

## The problem

Seen on the iQOO 13 (Android 16) on 2026-11-10:

- Android 15 gives each app 6 hours in 24 of the `dataSync` foreground
  service type. Several large downloads used it up. After that
  `startForeground` throws `ForegroundServiceStartNotAllowedException`
  and a running one gets "Foreground service timed out".
- A download that is not in a foreground service is a normal background
  job: Android holds it back when the phone is warm (thermal status 2 and
  up) and stops it for "thermal". It then sits at "Starting…" until the
  user pauses and resumes it with the app open.
- An app update drops the scheduled job until the app is opened again.

What is already fixed (commits c89240b, a4afb45): a stopped download goes
back to queued and resumes from the `.part` file, a dropped connection is
retried, a removed model can be downloaded again, and queued downloads are
re-enqueued when the app comes to the front. None of that makes Android
run the job while the phone is warm or the time is used up.

## The fix: user-initiated data transfer jobs

Android 14 (API 34) has a job type for exactly this: a file transfer the
user asked for. `JobInfo.Builder.setUserInitiated(true)`.

- It is not an FGS type, so the `dataSync` time limit does not apply.
- It has a notification that the user sees and can stop from the Task
  Manager ("Active apps").
- It is held back much less than a plain job.
- It needs a network constraint, the `RUN_USER_INITIATED_JOBS` permission,
  and must be scheduled while the user is in the app (the tap on
  Download, Resume, or a notification action).

WorkManager 2.11 does not expose it, so this goes through `JobScheduler`
directly, only where `Build.VERSION.SDK_INT >= 34`. minSdk is 31, so
Android 12 and 13 keep the WorkManager path unchanged.

## Design

1. `DownloadJobService : JobService`, one job per download, job id from the
   row id. `onStartJob` starts a coroutine that runs the same
   `Downloader.download(...)` the worker runs and returns true (still
   working). Its notification comes from `setNotification(params, id,
   notification, JOB_END_NOTIFICATION_POLICY_DETACH)` and is the same
   progress notification with Pause and Cancel.
2. `onStopJob` cancels the coroutine (the read now ends at once, see
   Downloader), marks the row QUEUED, and returns true so the system
   reschedules it. Which stop reasons keep the user-initiated flag on the
   retry is the main unknown below.
3. Share the worker's body, not its framework: move what `doWork` does
   (row lookup, `Downloader` call, `recordDownloaded`, the `stopped()`
   mapping to QUEUED/FAILED) into one class that both the worker and the
   job service call. **Done:** `DownloadRun` (the run), `stopOf` in
   `DownloadStop.kt` (how a run ended → the row's state) and
   `DownloadNotification`; `DownloadWorker` is now a thin adapter. Tested
   in `DownloadRunTest` and `DownloadStopTest`. A job service passes
   `onStopJob` as `isStopped`, and `stoppedByApp` as
   `params.stopReason == JobParameters.STOP_REASON_CANCELLED_BY_APP`
   (API 31+, so every Android this app runs on).
4. `DownloadRepository.enqueue` picks the engine: API 34+ schedules the
   job; below that, WorkManager as now. `pause` and `cancel` call
   `JobScheduler.cancel` as well as `cancelUniqueWork`.
5. Estimated bytes: `setEstimatedNetworkBytes(size - bytesDone, 0)`, and
   `setTransferredNetworkBytes` as it goes, so the Task Manager shows the
   progress.
6. Constraints: unmetered unless the user allowed mobile data, as now
   (`setRequiredNetworkType(NETWORK_TYPE_UNMETERED/ANY)`).
7. `restartStalled` (on app foreground) schedules the job again, which is
   allowed there because the app is visible.
8. Manifest: `RUN_USER_INITIATED_JOBS`, and the service with
   `android:permission="android.permission.BIND_JOB_SERVICE"`.
   `FOREGROUND_SERVICE_DATA_SYNC` and the WorkManager service entry stay
   for Android 12 and 13.

## Unknowns to settle on the phone before building all of it

These decide the design, so test them with a small throwaway job first
(an hour of work), on the real phone, warm:

- When the system stops a user-initiated job (thermal, quota, network
  lost) and we reschedule from `onStopJob`, is the retry still
  user-initiated, or does it become a normal job that Android holds back
  again? If it is a normal job, the app-foreground restart is still the
  recovery path, and we say so in the library ("Tap to continue").
- Does the job run at all when scheduled from the notification's Resume
  action with the app closed? The documented rule is "app visible, or an
  exempt trigger such as a notification action".
- Does it survive the process being killed and an app update?
- Does it run while the phone is at thermal status 2-3? This is the case
  that failed with WorkManager.

If the answers are bad, the fallback is what we already have, and we keep
it.

## Tests

- Unit: the shared download body (the `stopped()` mapping already covered
  in DownloaderTest and the worker's states).
- On the phone, with the same method as 2026-11-10: start a download,
  `kill -9`, open nothing, watch the `.part` grow; repeat with the phone
  warm and with `RUN_ANY_IN_BACKGROUND` set to ignore; check the Task
  Manager entry and its Stop button.

## Not in scope

- No change on Android 12 and 13.
- No mobile-data prompt beyond the existing setting.
- No background scheduling without a user action (the type forbids it).

## Size

About two days: half a day for the spike above, a day for the service and
the shared body, half a day for the phone tests.
