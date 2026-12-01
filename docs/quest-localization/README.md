# Quest Localization

Can a Meta Quest headset on the robot tell us where we are on the field better than wheel odometry
alone? This branch is for finding out with a **Quest 3S**. It starts on a desk with a laptop and a
headset. The finished labs are meant to be integrated into the robot code later.

> **Status (December 1, 2026): built and tested with a simulated headset.** Nothing here has been run on
> a real headset or a SystemCore yet. Each document says what
> was tested, what was read from source, and what is still unknown.

## Documents

| Document | Read it for |
|---|---|
| [Research.md](Research.md) | Which libraries exist, whether they work with WPILib 2027 alpha-8, the rules, and the risks |
| [Testing-Guide.md](Testing-Guide.md) | Setting up a headset, connecting it to a laptop simulation, and measuring AprilTag distances |
| [Spec.md](Spec.md) | The proposed design: finished labs and a class to integrate (approved and built) |
| [Integration-Guide.md](Integration-Guide.md) | Moving the finished code into the robot project |
| [quest/app](../../quest/app/README.md) | Where to download the headset app that matches the library |

## Try it now, without a headset

1. Simulate the robot (`./gradlew run`, or `gradlew run` on Windows).
2. In the Sim GUI's **NetworkTables** window, open **Transitory Values → SchedulerLab** and set
   **questSim** to **true**.
3. Set **lab9** to **true**, then **lab10**, and so on to **lab16**. Read the explanations in the terminal.

## Short answers

**Which library?** [QuestNav](https://github.com/QuestNav/QuestNav) (MIT license). It's the only
actively maintained one we found that reads the headset's pose.

**Does it work with alpha-8?** Yes, as a development snapshot: version `26a13b4-dev`. It was built
together with this project's other vendor libraries on alpha-8, and it exchanged poses and pose
resets with a *simulated* headset. There is no official 2027 release yet. Beta 1 is expected to
break it until QuestNav publishes a new build.

**Do we have to port anything?** No. If the snapshot ever disappears, the MIT-licensed source can
be copied into a project.

**Can we test with only a laptop?** Yes, by design. QuestNav has a *Debug IP Override* setting that
points the headset at the laptop running the simulation. A Mac or a Windows PC can be used.

**Can we point it at an AprilTag and measure distance?** Yes, the Quest 3S can, with limits:
QuestNav doesn't send tag distances to the robot program. See
[Testing-Guide.md, Part 4](Testing-Guide.md#part-4-apriltags-and-distance) for the ways to get one.

**Do we need a SystemCore?** Not to start. A bare board is enough for the later step of checking
networking, deployment and startup order. It needs no sensors or motors.

**Is it legal in 2027?** Unknown until the 2027 manual is published in January. We found nothing in
the 2026 manual that bans it. See [Research.md](Research.md#frc-rules).
