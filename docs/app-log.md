# App log: where it lands, what is lost and what is not

Two copies of every line are written by `AppLog` (`AppLog.kt`):

- `filesDir/logs/app-yyyyMMdd.log` - the private chunk, one file per local day, pruned after 30 days.
- `Download/za002-launcher/logs/app-yyyyMMdd.log` - the MediaStore copy, appended line by line
  (`LogMirror.kt`), so it is readable over ssh and by the Files app without adb.

`logcat` also gets `log write failed` / `log mirror failed`, but `logcat` is blocked for the Termux
uid on this unit, so the Downloads copy is the primary.

## Loss paths and how each is covered

| Path | Covered by |
| --- | --- |
| Process killed (low memory, owner swipes it away) | Every line is mirrored as it is written; there is no 10 s window of unmirrored lines. `appendText` + mirror open/close each line, so nothing is buffered in userspace. |
| App restarted the same day, chunk already mirrored | `LogMirror.open` queries `DISPLAY_NAME + RELATIVE_PATH`, reads the document's `SIZE` and resumes there (capped at the private file's length), so the day is not appended twice. |
| Midnight roll | `logChunkName` switches to the new date; the new document is created on its first line, the old one stays in Downloads. |
| Private file deleted by the platform | The next `appendText` recreates it (`dir.mkdirs` + append); already mirrored lines are unaffected. |
| `filesDir` unwritable (disk full, SELinux change) | `append` catches it and logs `log write failed` once per failure on logcat. No file copy is possible in that state; the Downloads copy of earlier lines stands. |
| Downloads document deleted by the owner | The next mirror call queries, finds nothing, inserts a fresh document and starts at offset 0. The private chunk is then copied in full, so the day is not lost - it may repeat lines that were already deleted. |
| MediaStore denies insert/open (`SecurityException`, `IllegalStateException`) | `mirror` returns the exception as the reason; `AppLog` writes `log mirror failed: <Class>: <message>` to logcat once per distinct reason and keeps appending to the private file. It is deliberately **not** appended to the log, which would recurse. |
| Two `AppLog` instances in one process | `AppLog.shared(context)` returns one instance for the activity and the capture service, which is what produced the duplicated timestamps in the 2026-12-12 chunks. |
| Service and activity in different processes | Not possible on this build: `ScreenCaptureService` has no `android:process`, so both run in the launcher process and share `AppLog.shared`. |
| Retention | Private chunks older than 30 days are deleted when a new chunk opens. Mirrored documents are not pruned by the app: they stay in Downloads until the owner deletes them. |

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
