# Testing Guide: Quest on a Desk

How to connect a headset to a simulated robot, what to measure, and when a SystemCore is needed.

> The headset steps come from QuestNav's source code and documentation. **They haven't been run on a
> headset yet.** Steps marked *(untried)* are our inference. Please correct this page as you go. The labs
> have been run with a simulated headset.

## Part 1: What you need

| Test | Headset | SystemCore | Other |
|---|---|---|---|
| T0: simulated headset | No | No | Laptop |
| T1: headset + simulation | Quest 3 or 3S | No | Laptop, USB data cable or a private Wi-Fi network |
| T2: AprilTag distance | Quest 3 or 3S | No | T1, two printed tags, tape measure, stand |
| T3: headset + SystemCore | Quest 3 or 3S | **Yes, bare board** | Board power, network (Part 6) |
| T4: on a robot | Quest 3 or 3S | Yes | Wired Ethernet adapter, rigid mount |

**Headset model:** we use a **Quest 3S**, the model QuestNav recommends. The app also supports the
Quest 3. The Quest 2 and Pro aren't listed as supported.

**Developer mode** needs a verified Meta developer account belonging to someone **18 or older**, so a
mentor should own it.

## Part 2: Set up the headset

1. Update the headset's OS fully. This can take several rounds. The beta app failed to install on
   v74, and the default tag resolution needs v83 or later. The exact minimum is unknown.
2. Turn on developer mode in the Horizon phone app.
3. Download the app and check its SHA-256, as described in [`quest/app`](../../quest/app/README.md). It's a
   development build, which AprilTag work needs. Other versions are in
   [Research.md](Research.md#app-versions).
4. Install it:
   - **Easiest (release build, Mac or Windows):** [setup.questnav.gg](https://setup.questnav.gg/) in
     Chrome or Edge. It also installs KeepAwake and **turns off Wi-Fi**. Turn Wi-Fi back on if you'll
     use it for testing.
   - **Development build:** run `adb install questnav-26a13b4-dev.apk`. Uninstall the release
     first, because the two are probably signed differently *(untried)*. `adb` is part of Google's
     Android SDK Platform Tools.
5. Allow **Headset Cameras** when asked. AprilTags need it.
6. The in-headset keyboard for the team number doesn't work in 3.0.0-beta
   ([#193](https://github.com/QuestNav/QuestNav/issues/193)). Use the web page at
   `http://<headset-ip>:5801`.

**It doesn't have to be worn.** [KeepAwake](https://github.com/QuestNav/QuestNavKeepAwake) keeps it
awake; tape over the proximity sensor is the fallback on a Quest 3. Put it on once at the start to
confirm tracking, and don't cover the cameras.

> The web page has no password. Keep the headset off shared networks, including school Wi-Fi.

## Part 3: Connect it to the simulation

Start the simulation first (`./gradlew run`, or `gradlew run` on Windows), then check that it's
listening on port 5810:

```sh
lsof -nP -iTCP:5810 -sTCP:LISTEN        # macOS
netstat -ano | findstr 5810             # Windows
```

### Option A: USB cable (no network needed) *(untried)*

```sh
adb reverse tcp:5810 tcp:5810
adb forward tcp:5801 tcp:5801
```

Open `http://localhost:5801` and set **Debug IP Override** to `127.0.0.1`. Run both commands again
each time you replug the cable. If `adb` sees two devices, choose the USB one with `-s`. The headset
may show "No Adapter Found", which is only a display message.

### Option B: Wi-Fi

1. Put the laptop and headset on the same **private** router or hotspot. School and guest networks
   often block devices from reaching each other.
2. Find the laptop's IP address: `ipconfig getifaddr en0` on a Mac, `ipconfig` on Windows.
3. Open `http://<headset-ip>:5801` and set **Debug IP Override** to that address. It must be four
   numbers, such as `192.168.1.20`. Host names don't work.
4. Allow Java through the firewall. On Windows, allow the WPILib JDK's `java.exe` on private **and**
   public networks. On a Mac, allow incoming connections for `java` if the firewall is on.

### Option C: USB-Ethernet adapter

Connect the headset's adapter and the laptop to one router that hands out addresses, turn the
headset's Wi-Fi off, and set the override to the laptop's address. Use an adapter from
[QuestNav's list](https://questnav.gg/docs/getting-started/adapters). There are reports that Quest 3
USB-Ethernet stopped getting addresses after the April 2026 update, so **check that yours gets one
before buying more.**

### Is it connected?

`http://<headset-ip>:5801/api/status` (or `localhost:5801` for Option A) should show
`networkConnected: true` and `isTracking: true`.

> **Going back to a real robot:** set the **team number**. In the release app that clears the override,
> and saving an empty override does nothing.

## Part 4: AprilTags and distance

The app (Quest 3 and 3S) finds **36h11** tags itself and blends them into the headset pose. Four things
to know first:

- It sends the robot **only the blended pose**: no tag IDs, tag poses or distances.
- The tag size is fixed at **165.1 mm** (6.5 in), measured across the black square. A print that's
  1% too small makes every distance 1% too large.
- Tags that aren't in the loaded field layout are ignored, so you upload a layout with your tags.
- The default minimum is two tags and the maximum distance is 4 m. **Plan on two tags.** A pending
  change would require it.

### Four ways to get a distance

| Method | Measures | Notes |
|---|---|---|
| **A. Headset log** | The Quest's AprilTag measurement | Easiest *with tag fusion*. Read the `dist=` value |
| **B. Pose math in robot code** | Quest tracking | No tag detection. Place the headset at a taped point, `setPose` it there, then compute the distance from the live pose to the tag's known position |
| **C. Pose math + tag fusion** | The whole system | As B, but the app corrects the pose from the tags |
| **D. Webcam + WPILib `AprilTagDetector`** | The detection code only | Uses the laptop camera in simulation. Calibrate that camera first. **Doesn't test the Quest** |

Start with **B**, because it needs no tag setup and shows how poses and transforms work. **Turn tag
detection off in the web page first**: it's on by default, and leaving it on turns B into C. Then turn
it back on and do **A**. If they disagree, finding out why is the interesting part.

> **Known bug:** [#180](https://github.com/QuestNav/QuestNav/issues/180) reports that a pose reset mixes
> up coordinate frames in the code that became 3.0.0-beta. Later development builds changed that code.
> After a reset, wait for a few frames and check the pose before measuring.

### Method A, step by step *(untried)*

1. Print two 36h11 tags at 100% scale and **measure the black squares**: 165.1 mm.
2. Fix them to a wall at taped positions. Measure each tag's center.
3. Make a WPILib layout JSON with exactly those two tags. Upload it in the web page's AprilTag tab and
   restart the app.
4. Put the headset on a stand, level, facing the tags.
5. Read `http://<headset-ip>:5801/api/logs?count=200` and find
   `PoseLib estimate: … tags=2 … dist=1.98m`. It is the average 3D distance from the headset to the
   tag centers it used.
6. With the tape measure, measure from between the lenses to each tag center, and average the two.
7. Record 30 readings at each of 1, 2, 3 and 3.5 m.

| Taped (m) | Mean `dist` (m) | Error (m) | Spread (m) |
|---|---|---|---|
| 1.0 | | | |
| 2.0 | | | |
| 3.0 | | | |
| 3.5 | | | |

- Error **grows in proportion to distance:** suspect the printed size or the camera calibration.
- Error is **constant:** suspect the lens offset or where you measured from.

## The labs

Start a lab by setting its flag, under **SchedulerLab**, to **true**. Each switches itself off at the end
and prints a `RESULT` line.

| Lab | Shows | With the simulated headset, expect |
|---|---|---|
| `lab9` | Connection, frame rate, battery, versions | About 50 frames per second |
| `lab10` | Which way X, Y and heading point | +1.000 m, +1.010 m, 90.0° |
| `lab11` | Why the mounting offset matters | Headset moves 0.539 m, robot center 0.000 m |
| `lab12` | Pose reset, accepted and refused | About 100 ms, then a refused reset |
| `lab13` | Disconnect, tracking loss and jumps | All three caught |
| `lab14` | Drift around a 4 m loop | 4.0 cm (it drifts 1 cm per meter on purpose) |
| `lab15` | Distance to a tag | Within 1 cm |
| `lab16` | Feeding a pose estimator (simulated headset only) | Wheels 36.1 cm off, with the Quest about 5 cm |

| Other flag | What it does |
|---|---|
| `questSim` | Turns the simulated headset on. It won't start if a real one is connected |
| `questNext` | With a **real** headset: "I've done that, go on" |
| `questSimDropout`, `questSimBlind`, `questSimJump` | Faults for the simulated headset: cable out, cameras covered, 1 m jump |
| `questTagX`, `questTagY`, `questTagZ` | Where the tag is in lab 15, in meters from your starting point |

With a real headset, labs 10, 11, 14 and 15 tell you what to move and wait for `questNext`. Lab 13 watches
for 30 seconds while you cover or unplug it. Live values are under `/Telemetry/SchedulerLab/Quest/`. In
AdvantageScope, `robotPose` and `rawPose` can be dragged onto a 3D view.

## Part 5: The test ladder

Do these in order. The limits are our proposals. Record the numbers even when a test fails.

| # | Test | Pass |
|---|---|---|
| 1 | Simulated headset: start, stop, restart | Pose appears, stale data rejected within 0.25 s, no exceptions |
| 2 | App alone | `isTracking: true`, stays awake 10 minutes unworn |
| 3 | Connect to the simulation | 72 or more frames/s for 5 minutes, reconnects within 10 s of a restart |
| 4 | Axes: slide 1 m forward, 1 m left, turn 90° counterclockwise | +X, +Y, +yaw; ±3 cm, ±2° |
| 5 | Drift: carry it around a taped rectangle and back, 5 times | ≤ 5 cm and ≤ 2° |
| 6 | Pose reset from robot code | Success reported, within 2 cm of the request |
| 7 | Tracking loss: cover the cameras 5 s, move 1 m, uncover | Data ignored within 0.25 s. Record the jump |
| 8 | AprilTag distance against tape | ≤ 3 cm or 3%, whichever is larger, from 1 to 3 m |
| 9 | Bare SystemCore: repeat 3, 6 and 7 | 5 of 5 power cycles, in both startup orders |
| 10 | On a robot, wired, Wi-Fi off | 10 minutes of driving with bumps, no undetected jump over 25 cm |

## Part 6: With a SystemCore

A bare board is enough. It shows that the real OS, deployment, networking and startup order work. It
doesn't improve the accuracy tests, so do those on the laptop.

Use OS image **14 or newer**, and run **WPILib: Deploy Robot Code**. Follow the
[Electrical Guide](../SystemCore-Electrical-Guide.md) for power. On alpha units, connecting USB-C
before power starts flash mode.

| Connection | Override | Notes |
|---|---|---|
| **1. The board's own Wi-Fi** | `172.30.0.1` | Simplest. Image 17+ shows the Wi-Fi details on the display. Bench only, because wireless isn't allowed on a competition robot *(untried)* |
| **2. Router or switch** | The board's address (`10.TE.AM.2` with a programmed radio) | Closest to a real robot. Needs a USB-Ethernet adapter for the headset *(untried)* |
| 3. Headset directly to the board's Ethernet port | | Avoid. Nothing hands out addresses |
| 4. Headset directly to the board's USB-A port | | Avoid. A similar device broke the board's USB-C networking ([#371](https://github.com/wpilibsuite/SystemcoreTesting/issues/371)) |

The board's USB-C address (`172.27.0.1`, or `172.26.0.1` on Windows) is for the laptop. A headset
plugged into the laptop can't reach it without a relay.

## Report what you find

For each test, write down: headset model and OS version, app version, library version, connection
type, lighting, and the numbers. Failures are as useful as passes.
