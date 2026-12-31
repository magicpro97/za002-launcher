# App log: where it lands, what is lost and what is not

Admitted log lines are written and mirrored by `AppLog` (`AppLog.kt`):

- `filesDir/logs/app-yyyyMMdd.log` - the private chunk, one file per local day, pruned after 30 days.
- `Download/za002-launcher/logs/app-yyyyMMdd.log` - the MediaStore copy, appended in batches
  (`LogMirror.kt`), so it is readable over ssh and by the Files app without adb.

`logcat` also gets `log write failed` / `log mirror failed`, but `logcat` is blocked for the Termux
uid on this unit, so the Downloads copy is the primary.

## Loss paths and how each is covered

| Path | Covered by |
| --- | --- |
| Process killed (low memory, owner swipes it away) | Pending async entries and the unmirrored routine tail may be lost; mirror coalesces at 24 lines or 8 seconds on append. Urgent admitted lines force mirroring when written; the existing synchronous crash path appends and mirrors directly. A stalled disk can still delay either path. |
| Logger overloaded or storage stalled | Bounded FIFO rejects new routine entries before using the urgent reserve; urgent entries can also be dropped when full. Recovery writes an aggregate overload diagnostic if storage permits. No producer performs disk work inline. |
| App restarted the same day, chunk already mirrored | `LogMirror.open` queries `DISPLAY_NAME + RELATIVE_PATH`, reads the document's `SIZE` and resumes there (capped at the private file's length), so the day is not appended twice. |
| Midnight roll | `logChunkName` switches to the new date; the new document is created on its first line, the old one stays in Downloads. |
| Private file deleted by the platform | The next `appendText` recreates it (`dir.mkdirs` + append); already mirrored lines are unaffected. |
| `filesDir` unwritable (disk full, SELinux change) | `append` catches it and logs `log write failed` once per failure on logcat. No file copy is possible in that state; the Downloads copy of earlier lines stands. |
| Downloads document deleted by the owner | The next mirror call queries, finds nothing, inserts a fresh document and starts at offset 0. The private chunk is then copied in full, so the day is not lost - it may repeat lines that were already deleted. |
| MediaStore denies insert/open (`SecurityException`, `IllegalStateException`) | `mirror` returns the exception as the reason; `AppLog` writes `log mirror failed: <Class>: <message>` to logcat once per distinct reason and keeps appending to the private file. It is deliberately **not** appended to the log, which would recurse. |
| Two `AppLog` instances in one process | `AppLog.shared(context)` returns one instance for the activity and the capture service, which is what produced the duplicated timestamps in the 2026-12-12 chunks. |
| Service and activity in different processes | Not possible on this build: `ScreenCaptureService` has no `android:process`, so both run in the launcher process and share `AppLog.shared`. |
| Retention | Private chunks older than 30 days are deleted when a new chunk opens. Private and owned mirrored logs share the existing 64 MiB quota; quota admission and cleanup are unchanged by the queue fix. |

## Bounded async writer resource contract

Base: `35a9e06f160a2bb035bd6a1d73f4789e6e5f081c` (reviewed local equivalent tree `dd57744aee52480ae03647395540c7f8c9db9316`); reuses prior PR #7. Previously, a single-thread executor used an unbounded queue. A blocked quota scan
or MediaStore call could retain an unlimited count of pending bodies indefinitely. This change only
bounds internal diagnostic logging; it does not change UI, vehicle signals, camera order, warning
behavior, disk quota, mirror cadence, or crash-handler behavior.

- Owner: the process-wide Hilt `AppLog` singleton; a daemon worker starts on first admitted entry
  and is owned until process exit. No recurring timer, polling, retries or additional workers.
- At most 256 waiting entries + one active write; at most 4,096 UTF-16 code units of retained body
  per entry (less than 2.01 MiB for queued/active body payload at 2 bytes per code unit, excluding
  object overhead and temporary append/caller allocations). An oversized async body retains its
  prefix and an explicit truncation marker. Synchronous crash traces retain existing segment-limit
  behavior, not this async text cap.
- Producers briefly serialize admission/accounting; they never wait for queue space, disk,
  mirror IPC or the append lock. Queue-pressure analogue: NORMAL admits routine and urgent
  diagnostics; REDUCED begins at 224 waiting entries, admitting only urgent allowlisted events;
  SUSPENDED at 256 rejects all new async events. These are logging backpressure bands, not global
  thermal policy. Admission resumes when capacity returns. The 32-slot urgent reserve is not a
  delivery guarantee and admitted entries are FIFO.
- The writer emits a best-effort `tag=carprobe applog overload droppedRoutine=N droppedUrgent=N`
  summary before the first eligible admitted entry when it observes accumulated losses. It reports
  immediately the first time and then at most once per 8 seconds by monotonic worker time. Both
  counters reset together only when a report is attempted; suppressed counts accumulate until a
  later eligible write. No timer, polling or shutdown flush is added. If traffic stops inside the
  interval, the last pending counts may remain in RAM and be lost on process exit. Persist/mirror
  can also fail; this is not a count of storage failures. The summary uses the queued entry's
  timestamp for log-chunk grouping and follows the existing routine mirror policy. Sustained
  overload adds at most one diagnostic append per interval, not one per admitted entry.
  The crash append is still
  synchronous and can contend with the writer's existing append lock if I/O stalls.
- Typed journal events share the same bounded queue and the existing one-in-flight
  slot, including optional evidence without capture; on rejection the slot is
  released immediately, with no fallback write or retry. Raw-only fallback (capture
  absent or slot occupied for ordinary diagnostics) is also subject to queue bounds.
  The capture identity is checked again at typed append; old-consent records cannot
  be replayed into a new generation. Optional producers still return false when
  rejected or busy. The aggregate overload diagnostic is raw-local, not a new
  trust-bearing export marker; it includes typed submissions rejected by queue
  pressure but not optional requests rejected before queue admission. Typed records
  are optional evidence and capture gaps never prove physical failure or success.
- No UI or interaction change; mock N/A. No extra dependencies, permissions or Android APIs.

Regression criteria: stall the writer via latch, fill routine capacity, reject a 1,000-entry burst
without waiting for space, admit the reserved urgent entry, reject overflow even for urgent,
release and verify FIFO recovery and aggregate counters. With a controlled monotonic clock, verify
sustained losses are retained (no report before 8 seconds) and emitted together at the boundary.
Verify oversized text truncation and
existing synchronous crash/mirror tests. These deterministic JVM tests were authored before the
source fix; local Android verification attempted using the offline Gradle runner but the required wrapper distribution is absent. Android build, benchmark, Perfetto/PSS and physical 10+ hour soak are NOT RUN;
runtime gate remains HOLD until evidence. On the ZA002 stationary bench, compare baseline and
candidate under identical release builds/workload, induced storage slowness where safe and mixed
normal demand; record PSS/Java heap, CPU/jank/ANR, queue loss diagnostics and recovery, disk quota,
and absence of HOME/preview regressions. No physical measurements are inferred from queue bounds.

## Did an alert reach the driver?

Counted, one line in ten seconds, never one per picture:

- `looks FRONT=22/860ms LEFT=4/2660ms upLEFT=200/80/60/90 ...`: real looks of each direction and the longest time it
  went unseen. `up` is the brightness of the top/right/bottom/left edge of the side picture as the detector gets it.
  By day the first number should be the largest; another one there means the picture lies on its side again.
- `shown front CAR/HEIGHT/3m=22(raw=7.0@148,46,39x27) CAR/HOLD/<2m=4(...) sideFar LEFT=12/raw8.4`: every number shown in
  front in these ten seconds, how many looks it stood there, and its last box (left,top,width x height in the 320x180
  picture). When the owner says "it read 3 m and was 1 m", find the time here. `HEIGHT` is the taped car formula, `WIDTH` a
  truck or a slice of a car read by its width, `PERSON` people and motorcycles (from the lens, never taped), `FISHEYE`
  the ground contact, `HOLD` a car that came near and that the detector then lost. `sideFar` counts looks with a
  vehicle beyond 5 m beside the car and the nearest box distance among them.
- `lane why noLane=18 inLane=3 slow=1 maxOff=0.12`: why no lane warning came. `noLane` no lane read, `inLane` offset
  within 0.40, `few` fewer than three readings in 2.5 s, `slow` under 30 km/h, `gear`, `staleUsb`, `signal`,
  `cooldown`, `late`, `off`, `warned`.
- `alert sound REAR.RATE=8 REAR.FAR=2 REAR_WARNING.PLAY=5 raw=8.7 notif=5/7 music=9/15 alarm=6/7 musicOn=true`: beeps
  and reasons for silence. `OFF` switched off, `FAR` behind but not near (box-fit `raw` over 10), `RATE` between two
  beeps, `ONE_LOOK` seen beside the car only once or falling back, `SAME_CAR` already announced, `STANDING` own car
  stands, `PLAY_VOL0` every stream is at zero, `ERROR_...` Android refused. Volumes are current/maximum.

One line per event:

- `warn side=LEFT level=RED dist=3 staying=true what=CAR raw=4.6 farRaw=null` starts, changes or ends (`level=none`) a
  side warning. `dist` is real metres, as on screen (accurate to about 20 %); `raw` is what the box height gives, for a car
  about 1.5 times as far. `farRaw` is the nearest vehicle on that side left out because it is beyond 5 m.
  `warn bs cam=FRONT` is only the corners of the front picture, not the mirrors.
- `alert banner text=... home=false covered=false`: the window over another app or a camera screen.
- `lead reminded ...`, `lead cancel why=moved|gear|stale|lost|aside|stayed|back|late ...`, `lead hold why=blocked by=...`.
- `cam reverse closed homeShown=false front=<app>`: which app was in front when the rear view was closed in R, or
  `no-usage-access`. Then `cam reverse reopen button shown`, `cam reverse reopened by driver from=button`, or
  `cam reverse reopen ignored from=... why=...`.

## Did the camera drop pictures? `camdraw`

One line about every 30 seconds while a camera screen shows a picture (`end=tick`), one when it closes or another
screen covers it (`end=close`), and one when it changes to another camera (`end=switch`):

`camdraw screen=SIDE_CAM/LEFT end=close sec=9.5 glFps=25.1 fps=24.8 maxGapMs=68 gaps60=1 gaps100=0 maxSwapMs=12 winFps=31.0 maxDrawMs=21 tier=NORMAL`

- `screen`: `HOME_AR`, `SIDE_CAM` (turn signal) or `FULL360`, then the camera; `R` is the reverse view.
- `glFps`: pictures the GL thread handed over, redraws included. The car's camera sends 25 a second.
- `fps`: pictures the window really drew. `glFps` near 25 with a lower `fps` means they are lost after the swap.
- `maxGapMs`, `gaps60`, `gaps100`: the longest wait for a picture, and how many waits were over 60 and 100 ms.
- `maxSwapMs`: the longest hand-over from the GL thread. Long swaps mean the GPU or the consumer is behind; short
  swaps with long gaps mean the main or render thread is.
- `winFps`, `maxDrawMs`: every draw of the window, also without a new picture, and the longest one until its buffer
  was on its way to the display. What the system's compositor does after that is not seen here.
- `tier`: the thermal and memory tier. It slows the detector only, never the picture.
