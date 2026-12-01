# Integration Guide: Moving the Quest Code into the Robot Project

The labs show the Quest code working. Your job is to move it into the robot code. Run labs 9–16 first
and read `QuestLocalizer.java`, so you know what it does.

> **Not proven on a headset yet.** Everything here passes with a simulated headset. Finish the
> [test ladder](Testing-Guide.md#part-5-the-test-ladder) with the Quest 3S before trusting it on a robot.

## 1. Before you start

- The robot project must be on **WPILib 2027 alpha-8** (Java 25). The code doesn't compile on 2026.
- Any command framework is fine. The package doesn't use one.

## 2. Copy two things

1. **The vendor library:** `vendordeps/questnavlib.json`.
2. **The package:** the whole `src/main/java/org/wpilib/schedulerlab/quest` folder. Change the
   `package` line in each of the five files to match where you put it. Nothing else changes.

| File | What it does |
|---|---|
| `QuestLocalizer` | Decides what to trust, converts headset poses to robot poses |
| `QuestConfig` | The settings |
| `QuestMeasurementConsumer` | The shape of the drivetrain method that receives measurements |
| `QuestIO` | What a headset connection can do |
| `QuestNavIO` | The real connection. The only file that knows about QuestNav |

**Don't copy** `QuestLabs` or the `questsim` folder. Do copy `QuestLocalizerTest` and `PortabilityTest` if
your project has tests. (In `PortabilityTest`, change the folder name.)

## 3. Measure the mounting offset

`ROBOT_TO_QUEST` goes from the robot's center, on the floor, to the point between the headset's lenses.
Measure in meters: X forward, Y left, Z up. Angles are how the headset is turned compared with the
robot. On a Quest 3S the lens plane isn't tilted. (On a Quest 3, include 7°.)

Check it with **lab 11**: turn the robot in place. If the robot's center seems to move, it's wrong.

## 4. Connect it to the drivetrain

```java
private static final Transform3d ROBOT_TO_QUEST =
    new Transform3d(
        new Translation3d(0.25, 0.10, 0.40),           // yours will differ
        new Rotation3d(0, 0, Math.toRadians(30)));

private final QuestLocalizer quest =
    new QuestLocalizer(new QuestNavIO(), QuestConfig.withDefaults(ROBOT_TO_QUEST));
```

Every loop, **after** the drivetrain has updated its odometry:

```java
quest.periodic();
quest.addMeasurements(drive::addVisionMeasurement);
```

The consumer takes `(Pose2d, double seconds, Matrix<N3, N1> stdDevs)`. That's the same as WPILib's pose
estimators, and the same shape as a vision measurement consumer in many team libraries. Create **one**
`QuestLocalizer` and call `periodic()` exactly once per loop.

> **The silent trap:** a pose estimator ignores vision measurements until its odometry has been updated,
> and again right after its pose is reset. No error is reported. Lab 16 shows this.

## 5. Set the pose, and set it again

Nothing is passed on until a pose reset is confirmed:

```java
quest.resetPose(new Pose3d(startingPose));
```

- **Keep the robot still** until `getResetState()` is `SUCCEEDED`. Expect about 0.1 s in simulation.
- It can fail. Check for `FAILED` and read `getResetMessage()`.
- Pass the **robot's** pose. The mounting offset is added for you.
- Whenever you reset the drivetrain's pose, reset the Quest's too, or the two will disagree.

| State | Meaning | What to do |
|---|---|---|
| `DISCONNECTED` | No frames for 0.12 s | Check the cable. Drive on wheel odometry |
| `NOT_TRACKING` | The headset is lost | Drive on wheel odometry |
| `STALE` | Frames arrive too late | Check the network and the robot's loop time |
| `NEEDS_RESET` | Working, but it may be in the wrong place | Reset from something you trust |
| `TRUSTED` | Measurements are passed on | |

**After any disconnect, tracking loss or jump it stays in `NEEDS_RESET` on purpose.** The headset might be
confidently wrong. Reset it from an **independent** source, such as an AprilTag seen by another camera.
Don't reset it from the drivetrain's own estimate without thinking: if that has drifted, the Quest
inherits the error and then reinforces it.

Show the state to the drivers. They need to know when the Quest isn't helping.

## 6. Use your own numbers

`QuestConfig.withDefaults` uses QuestNav's suggested standard deviations (2 cm, 2 cm, 5°). **Nobody has
published measurements behind them.** Use yours from labs 14 and 15: bigger numbers mean less trust.

- **Jump limit (0.5 m) and turn limit (45°)** are per frame. At 72 frames per second, 5 m/s is 0.07 m.
- If tag detection is on in the headset, its corrections can look like jumps. Decide whether you want
  tag detection on, and test that way.

## 7. On the robot

- [ ] Headset wired by Ethernet. **Wi-Fi and Bluetooth off** (2026 rule R707).
- [ ] **Team number set** in the app. This clears the Debug IP Override used at the desk.
- [ ] Rigid mount, cameras unobstructed, nothing touching the proximity sensor unless taped on purpose.
- [ ] App and library versions match. The robot log warns every 5 s if they don't.
- [ ] Logging of the state, latency, battery and tracking-lost count.
- [ ] Driver display of the state, and a button that resets the pose.
- [ ] The robot drives acceptably with the headset unplugged.

## 8. When things change

**WPILib Beta 1** will break the vendor library. When QuestNav publishes a new one, replace the JSON and
run the tests. QuestNav's details are only in `QuestNavIO`.

**The field origin moves** to the center of the field after alpha-8, with +X toward the blue wall. Nothing
in this package depends on the origin, but your starting poses, tag layouts and any "is it on the field?"
check do. It breaks **silently**.

**Don't add** an `x < 0` or `y < 0` field check, as older QuestNav examples do. With the new origin, those
are valid places.
