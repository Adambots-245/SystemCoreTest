# Design: Quest Localization Labs

**Status: approved and built December 1, 2026. It works with a simulated headset. Not yet run on a real
headset or a SystemCore.**

## Why

We want to use a Meta Quest 3S in 2027 for better odometry and localization. This branch holds
**finished, working labs** plus a self-contained localization class. Students' later job is to take
that class and **integrate it with the robot code**, so it has to be easy to lift out.

## Goals

1. Finished labs that run in simulation with a Quest 3S, and **without a headset** using a simulated one.
2. A `quest` package that can be copied into the robot project unchanged, except for its package name.
3. Output in the form a drivetrain already accepts, so integration is one call.
4. Numbers: drift, jump size, distance error, dropout behavior.
5. The same code runs in simulation and on a bare SystemCore.

## Not goals

- The robot integration itself. Students do that, in the robot project.
- A real drivetrain.
- Building or changing the headset app.
- Field coordinates. WPILib's field origin is about to change, so everything uses a local origin.
- Competition readiness.

**It fails even if it works when** the code can't be moved without dragging SchedulerLab along, or
when bad headset data can reach a pose estimator unnoticed.

## Prerequisite: alpha-8

Done, and merged to `main`. Checked with alpha-8 installed:

| Check | Result |
|---|---|
| `./gradlew clean build` | 8 of 8 tests pass |
| All 8 labs, alpha-7 compared with alpha-8 (headless) | Same printed output and end positions, apart from run IDs and timings |
| Robot program in simulation, each lab started by a separate network client | All 8 labs finish, no exceptions |

**Folder names:** alpha-8 installs *into* the `2027_alpha7` folder and keeps `2027_alpha7` as the year
key, by design. The GradleRIO version in `build.gradle` is what selects alpha-8.

## Approaches

**How to get QuestNav**

| Approach | Trade-off |
|---|---|
| **1. Pin the `26a13b4-dev` snapshot (chosen)** | One JSON file, tested on alpha-8. Will break at Beta 1 |
| 2. Copy the 2027 source in | Survives the host disappearing. About 5,100 lines to own |
| 3. Our own NetworkTables client | Must reimplement a protocol that's about to change |

**How much to hand the students**

| Approach | Trade-off |
|---|---|
| **A. Finished labs (chosen)** | Students get working code to study and integrate. Less discovery inside the labs; the integration is the challenge |
| B. Plumbing plus challenges | More discovery, but the robot code would depend on unfinished exercises |
| C. Library and docs only | Setup problems would use up the time |

A was chosen because the students' job is integration, so they need something that's known to work.

## Design

```
Quest 3S (QuestNav app)                 SimulatedQuest (no headset)
            \                              /
             \   NetworkTables /QuestNav  /
              v                          v
   +---------------- portable: quest package ----------------+
   |  QuestLocalizer                                         |
   |    frames -> trust check -> mounting offset -> robot pose|
   |  QuestConfig              QuestMeasurementConsumer      |
   +---------------------------------------------------------+
          |                                   |
          v                                   v
   QuestLabs (labs 9-16)            robot code, later:
   stays in SchedulerLab            quest.addMeasurements(drive::addVisionMeasurement)
```

### Portable part

Depends only on WPILib and QuestNav. **No Commands v2 or v3, no AdvantageKit, no SchedulerLab**, so it
fits whichever framework the robot code uses.

- **`QuestMeasurementConsumer`**: `accept(Pose2d pose, double timestampSeconds, Matrix<N3, N1> stdDevs)`.
  This is the same shape as `PoseEstimator.addVisionMeasurement`, so a drivetrain method reference
  fits.
- **`QuestConfig`**: the robot-to-Quest transform, standard deviations, maximum frame age (0.25 s), and
  the largest move (0.5 m) and turn (45°) between two frames. A turn limit was added while building: a
  heading jump is as harmful as a position jump.
- **`QuestLocalizer`**
  - `periodic()`: call once per loop. Calls QuestNav's `commandPeriodic()` and reads every unread frame.
  - `addMeasurements(consumer)`: passes on each *trusted* frame since the last call.
  - `resetPose(Pose3d robotPose)`: converts to a headset pose, sends it, and reports success or failure.
  - `getRobotPose()`, `getRawQuestPose()`, `getState()`.
- **`QuestIO` and `QuestNavIO`** (added while building): the headset connection behind an interface, so
  tests can play the headset and QuestNav's details stay in one file.

**States**

| State | When | Measurements passed on? |
|---|---|---|
| `DISCONNECTED` | QuestNav reports no connection | No |
| `NOT_TRACKING` | Connected, but the headset isn't tracking | No |
| `STALE` | The newest frame is too old | No |
| `NEEDS_RESET` | Before the first reset, after tracking was lost, after a disconnect, or after a jump over the limit | No |
| `TRUSTED` | None of the above | Yes |

Connection **and** tracking are both checked, because `isTracking()` stayed true after frames stopped.
`NEEDS_RESET` clears only when a reset is acknowledged **and** a frame captured after that is close to
the requested pose. The second part was added while building, because of
[#180](https://github.com/QuestNav/QuestNav/issues/180) and because QuestNav doesn't match answers to
requests.

### SchedulerLab part

- **`vendordeps/questnavlib.json`**, pinned.
- **`SimulatedQuest`**: publishes the same messages as the app, and answers resets. Desktop simulation
  only, off by default, and it won't start if a real headset is connected. Flags under
  `SchedulerLab/`: `questSim`, `questSimDropout` (stop sending), `questSimBlind` (lose tracking) and
  `questSimJump` (1 m jump). Adds a known drift and mounting offset, so labs have a right answer.
- **`QuestLabs`**: labs 9–16, started by flags like the existing labs. They require no mechanism, so
  they run while disabled.
- **Telemetry** under `/Telemetry/SchedulerLab/Quest/`: raw pose, robot pose, state, latency, battery,
  frame rate, tracking-lost count.

### Labs

| Lab | Demonstrates | Ladder |
|---|---|---|
| 9 | Connection: link, tracking, battery, frame rate, versions | 3 |
| 10 | Axes: which way X, Y and yaw point | 4 |
| 11 | Mounting offset: headset pose compared with robot pose | |
| 12 | Pose reset and its acknowledgement | 6 |
| 13 | Trust: dropout, tracking loss and jumps, and the state each one causes | 7 |
| 14 | Drift around a loop: distance and angle error | 5 |
| 15 | Distance to a tag at a known position | 8 |
| 16 | Feeding a pose estimator: simulated wheels that slip, with and without the Quest. **Simulation only** | |

"Ladder" is the list in [Testing-Guide.md](Testing-Guide.md#part-5-the-test-ladder). Lab 16 is
included because it's the closest rehearsal for integration, and it shows the
trap where `addVisionMeasurement` silently does nothing until odometry has been updated.

### Integration guide

[Integration-Guide.md](Integration-Guide.md), for the students:

1. Files to copy, the vendor library, and the package name to change.
2. Measuring the mounting offset. On a 3S the lens plane isn't tilted.
3. The one call that feeds the drivetrain, and where it goes in the loop.
4. Setting the first pose, and what to do in `NEEDS_RESET`.
5. Choosing standard deviations from our own measurements.
6. Wiring: wired Ethernet, Wi-Fi off, and clearing the Debug IP Override by setting the team number.
7. A checklist for Beta 1 and the field-origin change.

### Errors

- No headset, a disconnect or bad data must never throw from `robotPeriodic()`.
- The last NetworkTables value stays after a disconnect, so "has a value" isn't "connected".
- Version-mismatch warnings from QuestNav stay on.

## Testing

- **Unit tests:** every state and transition, the mounting offset both ways, stale and jump rejection,
  reset acknowledged and refused, nothing passed on unless `TRUSTED`.
- **Portability test:** the build fails if the `quest` package imports Commands v2, Commands v3,
  AdvantageKit or other SchedulerLab packages.
- **Simulation:** run labs 9–16 with `SimulatedQuest`. The existing 8 tests still pass.
- **Headset:** ladder 2–8 on the Quest 3S. Until this is done, the labs are *finished but unproven on a
  real headset*, and the docs must say so.
- **SystemCore:** ladder 9. Deploy from VS Code.

## Order of work

1. ~~Merge the alpha-8 branch.~~ Done.
2. ~~Vendor library, `QuestLocalizer` and `SimulatedQuest`, with tests.~~ Done.
3. ~~Labs 9–16.~~ Done.
4. ~~Integration-Guide.md.~~ Done.
5. Run with the Quest 3S. Correct the labs and guides.
6. Bare SystemCore.
7. Hand to the students.

## Risks

| Risk | Response |
|---|---|
| Beta 1 breaks the library | Stay on alpha-8 here until QuestNav publishes a new build |
| Downloads disappear | The app is attached to a Release ([`quest/app`](../../quest/app/README.md)). Source copy as a fallback for the library |
| QuestNav's protocol changes ([#203](https://github.com/QuestNav/QuestNav/pull/203)) | Only `QuestNavIO` and `SimulatedQuest` know about it |
| Field origin changes | Local origin only. On the Integration-Guide checklist |
| The robot code isn't on WPILib 2027 yet | Students integrate once it is. The portable part won't compile on 2026 |
| Headset tag corrections look like jumps | Tag fusion off for labs 9–14. Set the jump limit from lab 15 measurements |
| Not legal in 2027 | Desk work isn't affected. Decide after the January manual |

## Left to the builder

Class details and message wording, how `SimulatedQuest` publishes (second NetworkTables instance or the
same one), exact drift and offset values, and how the labs share the existing flag code.
