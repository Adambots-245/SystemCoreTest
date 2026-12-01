# Research: Quest Localization on WPILib 2027

Researched December 1, 2026. This area changes weekly, so check dates before relying on it.

- **Tested**: we ran it. No test used a real headset or a SystemCore.
- **Read**: from source code, a release, or an official document.
- **Reported**: from a forum post or another team.
- **Inferred**: our conclusion from the above.

## What the headset adds

A Quest tracks its own position with cameras and an inertial sensor (*visual-inertial odometry*, or
VIO). It doesn't slip like wheels do. It still drifts, and it only knows where it is *relative to
where it started*, so something has to tell it the starting position.

| Source | Strength | Weakness |
|---|---|---|
| Wheel odometry + gyro | Fast, always available | Wheel slip, hits, drift |
| Camera + AprilTags | Absolute field position | Needs a tag in view |
| Quest VIO | Smooth relative motion, no slip | Drift, can jump after losing tracking, needs a start pose |
| Quest VIO + headset AprilTags | Both of the above in one device | Beta feature, changing quickly |

Keep at least one absolute source that doesn't depend on the headset.

## Libraries

| Library | 2027 support | Verdict |
|---|---|---|
| [QuestNav](https://github.com/QuestNav/QuestNav) | Yes, on `main` and as a snapshot. Active, MIT | **Use this** |
| [YALL](https://github.com/Yet-Another-Software-Suite/YALL) | 1.0.0 released November 30, 2026 | Wraps QuestNav. Too new, and an extra layer. Look again later |
| [Robot-Sim-Example](https://github.com/juchong/QuestNav-Robot-Sim-Example) | 2026 only | Useful to read. License unclear, so don't copy it |
| QuestNavX, oculus-frc-streamer, pose-questimator, QuestNavTest | No | Inactive |

We found no first-party Quest support in AdvantageKit, YAGSL or PathPlanner, and no team's own
passthrough-camera AprilTag app. About 80 QuestNav forks exist, and we compared only 13.

**Alternatives to a Quest:** SystemCore has built-in vision for USB cameras (Limelight pipelines,
"under active development"). Limelight has an alpha-7+ vendor library. PhotonVision has a 2027
development build. These give absolute position from tags, so they complement the Quest.

## Is QuestNav compatible with alpha-8?

| Version | For | Java | Works here? |
|---|---|---|---|
| 2026-2.2.0 (last non-beta) | WPILib 2026 | 17 | No |
| 2026-3.0.0-beta (GitHub "Latest") | WPILib 2026 | 17 | No |
| **26a13b4-dev** (snapshot, November 26, 2026) | WPILib 2027, year `2027_alpha7` | 25 | **Yes** |

Vendor library URL:

```
https://maven.questnav.gg/snapshots/gg/questnav/questnavlib-json/26a13b4-dev/questnavlib-json-26a13b4-dev.json
```

SHA-256 of `questnavlib-java-26a13b4-dev.jar`:
`429fd7d7f4d09f44927b224e069de2738d02b9b7cfd1898e1172ca45e6d449c2`

The library is pure Java, with no native code. `2027_alpha7` is the right year key for alpha-8.

**Tested**
- It builds in this project on alpha-8 next to Commands v3, AdvantageKit and PathPlannerLib, and it
  loads in a unit test.
- The published sources compile with no errors on alpha-8, and the compiled classes are identical to
  the published jar.
- A simulated headset in the same process: 60 of 60 frames arrived, poses were up to 13.8 ms old,
  and a pose reset worked.
- A simulated *2026* headset app in a separate process: 400 of 400 frames arrived and a pose reset
  worked. This suggests the released 2026 app can talk to an alpha-8 robot, but the real app wasn't
  run.

**Not tested:** a real headset, a SystemCore, any QuestNav app (APK), Beta 1.

QuestNav's authors haven't validated it on SystemCore either. The author of the 2027 change
([#188](https://github.com/QuestNav/QuestNav/pull/188)) tested in simulation. We found no report of
any team running QuestNav on a SystemCore. (Chief Delphi and GitHub were searched. Discord wasn't.)

### If the snapshot goes away

| Option | When | Cost |
|---|---|---|
| **Pin the snapshot** | Now | One JSON file. Keep a backup copy of the JSON and jar |
| Copy the 2027 source into the project | The host disappears, or we need a fix | 9 files, about 5,100 lines (mostly generated). Include the MIT license text and note the source commit |
| Port the 2026 source | Not worth it | 8 files, 50 lines, but see the trap below |
| Write our own NetworkTables client | Not worth it | Must copy a protocol that's about to change |

> **Porting trap:** WPILib 2027 changed NetworkTables timestamps from microseconds to nanoseconds.
> A port that only renames packages compiles, then reports timestamps off by billions of seconds.

### Robot-side API

- `new QuestNav()`, and call `commandPeriodic()` every loop.
- `getAllUnreadPoseFrames()` returns `PoseFrame` records: `questPose3d`, `dataTimestamp`,
  `appTimestamp`, `frameCount`, `isTracking`. Timestamps are in seconds.
- `setPose(Pose3d)` takes the pose of the **headset**, not the robot.
- `isConnected()`, `isTracking()`, `getLatency()`, `getBatteryPercent()`,
  `getTrackingLostCounter()`, and callbacks such as `onTrackingLost`.
- Poses are 3D only. Some comments in the library show `setPose(Pose2d)` and `frame.questPose()`.
  **Neither exists.**
- Nothing in the API exposes AprilTags. Tag fusion happens in the headset app.

**Behavior to design around (tested with a simulated headset)**
- `isTracking()` stayed **true** 300 ms after frames stopped, while `isConnected()` went false.
  Check both.
- The app rejects a pose reset older than 120 ms by default. Without `flushLocal()` in the loop,
  requests were 90–103 ms old. With it, 5–20 ms. Standard robot base classes contain that call, but a
  custom loop may not.

### App versions

| App | Get it from | Notes |
|---|---|---|
| 2026-3.0.0-beta | [Releases](https://github.com/QuestNav/QuestNav/releases) | Fine for pose work (inferred). **Don't judge AprilTag accuracy with it:** it predates a lens-offset fix ([#194](https://github.com/QuestNav/QuestNav/pull/194)) |
| Development build `26a13b4` | [Run 45912685971](https://github.com/QuestNav/QuestNav/actions/runs/45912685971), artifact `questnav-dev-26a13b4…` | Matches the library. **Expires December 4, 2026 (UTC)** |
| Development build `dd08829` | [Run 46209748433](https://github.com/QuestNav/QuestNav/actions/runs/46209748433), artifact `questnav-dev-dd08829…` | Same library source. **Expires December 6, 2026 (UTC)** |

Downloading an artifact needs a GitHub login. Each is about 106 MB. A copy of the `26a13b4` build is
attached to our own Release. See [`quest/app`](../../quest/app/README.md).

### Changes on the way

| Change | Status | Effect |
|---|---|---|
| [#203](https://github.com/QuestNav/QuestNav/pull/203) protocol update | Open | Adds alignment state, reset epoch and protocol version; changes tracking status |
| [#197](https://github.com/QuestNav/QuestNav/pull/197) estimator recovery | Open | Handles recenters and outliers |
| [#206](https://github.com/QuestNav/QuestNav/pull/206) two-tag minimum | Open | One tag would no longer be enough for a pose update |
| [#204](https://github.com/QuestNav/QuestNav/pull/204) SystemCore docs | Open | Says not validated on SystemCore hardware |
| WPILib **Beta 1** | Date not found | WPILib calls it vendordep-breaking. Expect the snapshot to stop working |
| WPILib field origin ([#9590](https://github.com/wpilibsuite/allwpilib/pull/9590)) | Merged November 7, 2026, **after** alpha-8 | Origin moves to field center, +X toward the blue wall. It breaks code *silently* |

We found no QuestNav change for the new field origin. Its bundled layouts are 2025 and 2026, and its
documented `x < 0` / `y < 0` filter would reject most of a center-origin field. **Desk experiments
should use a local origin ("where the headset started") and no field coordinates.**

## Frames and mounting

FRC axes are X forward, Y left, Z up. The app converts from Unity's axes before publishing.

```
robot pose    = headset pose . transformBy( ROBOT_TO_QUEST.inverse() )
headset pose  = robot pose   . transformBy( ROBOT_TO_QUEST )
```

`ROBOT_TO_QUEST` is measured by hand from the robot's center to the point between the lenses. On a
Quest 3 the lens plane is tilted 7°, which has to be included. On a 3S it isn't tilted.

## Combining it with odometry (later)

SchedulerLab has no drivetrain, so it has nothing to fuse with yet. When there is one:

- The estimators are in `org.wpilib.math.estimator`, each with a 3D version.
- `addVisionMeasurement(pose, timestamp)` takes seconds on the `Timer.getMonotonicTimestamp()` clock.
- It **silently does nothing** until odometry has been updated, and again after `resetPose`.
- QuestNav's documentation uses standard deviations of 2 cm, 2 cm and 5°. Several teams use the same
  2 cm with 2°. We found no measurements behind either, so **measuring our own is a useful result.**
- After tracking loss, or a jump of more than about 0.5–1 m, stop using the Quest until it has been
  given a new pose (our recommendation).

## Accuracy teams have reported

All reported, from 2024–25 and older app versions. We found no controlled benchmark of current code.

- Within a few cm after 7 m, plus sideways drift, with one side camera blocked
  ([post](https://www.chiefdelphi.com/t/476083/82)).
- ±1 cm jitter, and no jumps with 16+ people blocking most of the view
  ([post](https://www.chiefdelphi.com/t/493969/12)).
- **Worse than well-tuned wheel odometry**, missing after about 2 cycles compared with about 5
  ([post](https://www.chiefdelphi.com/t/500368/8)).
- The pose jumped across the field twice at an event
  ([post](https://www.chiefdelphi.com/t/493969/36)).

Better localization isn't guaranteed. That's the question these experiments should answer.

## FRC rules

From the [2026 manual](https://firstfrc.blob.core.windows.net/frc2026/Manual/2026GameManual.pdf). The
2027 manual will be published in January, and rule numbers and text can change.

| Topic | 2026 rule | What it means |
|---|---|---|
| Wireless | **R707** limits "the only forms of wireless communication that may be used to communicate to, from, or within the ROBOT" | Wi-Fi and Bluetooth off; wired Ethernet only. Cameras aren't wireless devices under this rule |
| Cost | **R301**: "No individual, non-KOP item or software shall have a Fair Market Value (FMV) that exceeds $600 USD." | Quest 3S ($349.99 / $449.99) is clear. Quest 3 ($599.99) is under by one cent. Confirm current prices |
| Battery | **R602** allows batteries integral to a COTS computing device (conditions apply) | The headset appears to fit (inferred) |
| Lasers | **R203-D** allows only Class 1 or Exempt | Meta's classification is **unknown**. Get the document |

- We found no mention of Quest, QuestNav or headsets in the 2026 manual or Team Updates.
- The official Q&A couldn't be read without logging in, so **whether it has a ruling is unknown.**
- FIRST's 2027 rule previews ([part 1](https://www.firstinspires.org/community-blog/2026-event-robot-rule-preview-for-2027-season-part-1),
  [part 2](https://www.firstinspires.org/community-blog/2026-event-robot-rule-preview-for-2027-season-part-2))
  loosen the USB battery rule and don't mention headsets. They're drafts.

## What has to be true before competition use

1. QuestNav publishes a build for the WPILib version used in season.
2. The 2027 manual allows it, including the laser and wireless rules.
3. It passes the tests on a SystemCore and on a moving robot.
4. The field-origin change is handled.
5. Measured accuracy beats our tuned wheel odometry.
