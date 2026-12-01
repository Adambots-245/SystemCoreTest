# How the Labs Work: Commands v3 Explained

This guide explains what happens inside SchedulerLab when you run a lab. It covers what a
coroutine is, what `yield()` does, how the scheduler decides what runs each cycle, and how
commands start, wait for, and interrupt each other. Each lab then gets a walkthrough of its code
and a few experiments to try.

**Before you start:** get the simulator running and make sure you can start a lab and see the
mechanism. [`Watching-the-Labs.md`](Watching-the-Labs.md) shows how. It helps to keep
`src/main/java/org/wpilib/schedulerlab/Labs.java` open next to this guide.

If you've used Commands v2 (the 2025–2026 command framework), the ideas are similar, but the
way you write a command is different. Section 7 maps the old names to the new ones.

---

## 1. The big picture

Every robot program is a loop. SchedulerLab uses `TimedRobot`, which calls `robotPeriodic()`
every **20 milliseconds**, 50 times a second. Each call is one **cycle** (also called a *tick*
or *loop*). In SchedulerLab, `robotPeriodic()` does three things:

```java
// Robot.java
public void robotPeriodic() {
  Scheduler.getDefault().run();   // 1. give every running command its turn
  // 2. update the Mechanism2d drawing and publish telemetry
  // 3. update the Driver Station display
}
```

All the interesting work happens inside `Scheduler.run()`. Three kinds of objects are involved:

| Thing | What it is | In SchedulerLab |
|---|---|---|
| **Mechanism** | A part of the robot that only one command should control at a time | `Elevator`, `Wrist`, `Intake` |
| **Command** | A piece of behavior, such as "move the elevator to 1.5 m" | `elevator.moveTo(1.5)`, each lab |
| **Scheduler** | Decides which commands run, and gives each one a turn every cycle | `Scheduler.getDefault()` |

The mechanisms here are simulated. An `Elevator` is just a number (its height). Every cycle a
command can call `stepToward(goal)`, which moves that number 0.02 m closer to the goal. At 50
cycles a second that's 1 m/s. A real elevator would set a motor instead, but the command code
would have the same shape.

---

## 2. Key terms

### Command

A command has four parts:

1. **Requirements:** the mechanisms it needs to own while it runs.
2. **A body:** the code it runs.
3. **A priority:** an integer, 0 by default, used when two commands want the same mechanism.
4. **A name:** what shows up in telemetry and the console. Every command must have one.

You build a command in that order, and the name always comes last:

```java
Command.requiring(m_elevator)      // 1. requirements
    .executing(co -> { ... })      // 2. the body ("co" is the coroutine, explained next)
    .withPriority(10)              // 3. optional; leave it out for priority 0
    .named("Lab1 body");           // 4. the name, which also builds the command
```

A command with a single requirement has a shorthand, `mechanism.run(body)`, which is how
`Elevator.moveTo()` is written.

### Coroutine

A **coroutine** is a function that can **pause in the middle and continue later from the same
spot**, with all its local variables intact. A normal Java method runs from top to bottom without
stopping. A coroutine is like reading a book with a bookmark: you read a page, put the bookmark
in, go do something else, and pick up exactly where you left off.

Every command body is a coroutine. That's what lets you write a command as one ordinary piece of
code that runs across many cycles:

```java
// Elevator.moveTo()
run(coroutine -> {
  while (!atGoal(goalMeters)) {
    stepToward(goalMeters);   // move 0.02 m
    coroutine.yield();        // pause here until the next cycle
  }
})
```

This loop runs once per cycle, not all at once. Moving 1.5 m takes 75 passes through the loop,
spread over 75 cycles (1.5 seconds). Between passes, the robot program is free to run other
commands, update the dashboard, and so on.

Under the hood, the scheduler uses a feature of the Java runtime called **continuations** to save
and restore the coroutine's place. You don't need to know how that works. That's also why the
build adds some extra Java options when it runs tests; GradleRIO sets them up for you.

### `yield()`

`coroutine.yield()` means **"I'm done for this cycle. Pause me, and continue me next cycle."**
It's the bookmark from the analogy above.

The scheduler is **cooperative**: it can't take control back from a command. It waits for the
command to yield. Each command gets its turn, runs until it calls `yield()` or finishes, and then
the scheduler moves on to the next command. So:

- A loop **with** a `yield()` is fine. It does one step per cycle.
- A loop **without** a `yield()` never gives control back. The whole robot program freezes:
  nothing else runs, telemetry stops, and the robot stops responding.

Because that mistake is so easy to make, WPILib's compiler plugin checks for it. **Every loop in
a command body must call `yield()` directly inside it**, or the build fails with an error such
as ``Missing call to `co.yield()` inside loop``. The error uses whatever name you gave the
coroutine. "Directly" matters: an outer loop whose only
yields are inside an inner loop still fails. That's why `Wrist.sweep()` has an extra
`coroutine.yield()` at the bottom of its outer `while (true)` loop.

Never use `Thread.sleep()` in a command. It doesn't yield, so it freezes the robot program for
the whole sleep. Use `coroutine.wait(...)` instead.

### Ways to pause

All of these are built from `yield()`. They're shortcuts for common loops.

| Call | What it does | It's the same as |
|---|---|---|
| `co.yield()` | Pause until the next cycle | |
| `co.wait(Seconds.of(1))` | Pause for a length of time | A loop that yields until a timer passes 1 s |
| `co.waitUntil(() -> cond)` | Pause until a condition is true | `while (!cond) co.yield();` |
| `co.waitUntil(() -> cond, Seconds.of(2))` | Same, but give up after 2 s | |
| `co.park()` | Pause forever. The command only ends when something cancels it | `while (true) co.yield();` |

`park()` is useful for commands that should hold a state until told to stop. `Intake.runRollers()`
turns the rollers on and parks. The `idle()` command each mechanism uses as its default is also
just a `park()` at the lowest priority.

### Requirements, ownership and conflicts

When a command that requires the elevator starts, it **owns** the elevator until it ends. Two
commands **conflict** if they require any of the same mechanisms. Only one of them can run at a
time, and the scheduler uses priority to decide which.

### Priority

Priority is a whole number. When a new command conflicts with one that's already running:

- **Equal or higher priority:** the new command **interrupts** the old one. The old one is
  canceled, and the new one takes over.
- **Lower priority:** the new command is **rejected** and never starts. The running one keeps
  going.

`Command.LOWEST_PRIORITY` and `Command.HIGHEST_PRIORITY` are the two extremes. Most commands use
the default, 0.

### Default command and `idle()`

A mechanism's **default command** runs whenever no other command owns that mechanism. In
Commands v3, a mechanism has no default command until you set one. Each mechanism in SchedulerLab
sets one in its constructor:

```java
public Elevator() {
  setDefaultCommand(idle());
}
```

`idle()` owns the mechanism and does nothing (it parks), at the lowest priority, so any other
command can take over. It's named after the mechanism, such as `Elevator[IDLE]`. A real robot
would usually override `idle()` to stop the motors.

### Cancel, interrupt and complete

A command can end three ways:

| How | What happened | What runs |
|---|---|---|
| **Completed** | Its body reached the end | Nothing extra |
| **Canceled** | Something stopped it early: `scheduler.cancel(cmd)`, its parent ended, or it lost an `awaitAny` race | Its `whenCanceled(...)` hook, if it has one |
| **Interrupted** | It was canceled *because* a conflicting command with equal or higher priority started | Also its `whenCanceled(...)` hook |

When a command is canceled, its body simply never resumes from its last `yield()`. Cleanup that
must always happen goes in `whenCanceled(...)`. That's how `Intake.runRollers()` turns its rollers
off.

### Parent and child commands

A command's body can start other commands. Those are its **children**, and it is their
**parent**.

| Call | What it does |
|---|---|
| `co.fork(a, b)` | Start the children, and keep running the parent's next line right away |
| `co.await(a)` | Start a child and pause the parent until the child finishes |
| `co.awaitAll(a, b)` | Start several children and pause until **all** of them finish |
| `co.awaitAny(a, b)` | Start several children, pause until **one** finishes, then cancel the rest |

Two rules make this safe:

1. **Children never outlive their parent.** When a parent ends for any reason, every child
   still running is canceled.
2. **A child owns only its own mechanisms, and only while it runs.** The parent doesn't have to
   require anything. Lab 2's parent requires nothing at all, and its children take the elevator
   and wrist only while they're moving them.

A child starts running **in the same cycle** it's forked or awaited. It doesn't wait for the next
cycle, so a deep stack of commands inside commands doesn't fall behind.

### Groups

Groups are ready-made commands built from other commands:

| Builder | Runs | Ends when | Automatic name |
|---|---|---|---|
| `Command.sequence(a, b)` or `a.andThen(b)` | One after another | The last one finishes | `A -> B` |
| `Command.parallel(a, b)` or `a.alongWith(b)` | At the same time | **All** finish | `(A & B)` |
| `Command.race(a, b)` or `a.raceWith(b)` | At the same time | **Any** finishes; the rest are canceled | `(A \| B)` |
| `new ParallelGroupBuilder().requiring(a).optional(b)` | At the same time | All the `requiring` ones finish; the `optional` ones are canceled | `[(A) * (B)]` |

They're written with the same tools you just saw: a sequence group's body is a loop that calls
`await()` on each command in turn.

One difference from `fork`/`await`: **a group owns all of its members' mechanisms for its whole
run**, not just while each member is running. Lab 8 shows this happening.

### Triggers, bindings and scopes

A **trigger** watches a condition, such as a button, a sensor, or a NetworkTables value. A
**binding** connects it to a command:

```java
new Trigger(flag::get).onTrue(lab);   // start "lab" when flag changes from false to true
```

The scheduler checks every trigger once per cycle. Other bindings include `onFalse`, `whileTrue`
(run while the condition is true, cancel when it goes false) and `toggleOnTrue`.

Every binding also remembers its **scope**, meaning where it was created:

- **Global:** created at startup, outside any command. It lasts for the whole program.
- **OpMode:** created inside an opmode. It's removed when that opmode ends.
- **Command:** created inside a running command. It's removed when that command ends.

Lab 5 demonstrates a command-scoped trigger.

### `ScheduleResult`

`scheduler.schedule(cmd)` returns a `ScheduleResult` that tells you what happened:

| Result | Meaning |
|---|---|
| `Success` | The command was scheduled |
| `AlreadyRunning` | It was already running, so nothing changed |
| `LowerPriorityThanRunningCommand` | Rejected. `alreadyRunning()` tells you which running command outranked it |
| `LowerPriorityThanQueuedCommand` | Rejected. `queuedCommand()` tells you which command waiting to start outranked it |
| `RequiresUnsafeMechanisms` | Rejected. The robot is disabled and the command needs a mechanism that isn't controllable while disabled. The lab mechanisms allow it, so you won't see this one in the labs |

---

## 3. What happens in one scheduler cycle

Each call to `Scheduler.run()` goes through these steps in order:

1. **Clean up scopes.** Cancel commands, and remove triggers, whose scope has ended.
2. **Enforce disabled mode.** While the robot is disabled, cancel any command that needs a
   mechanism that isn't controllable while disabled. The labs' simulated mechanisms are, so
   nothing is canceled here.
3. **Run periodic callbacks** added with `addPeriodic` or `sideload`. SchedulerLab doesn't use
   any.
4. **Check every trigger.** A trigger whose condition changed schedules or cancels its command.
   A command scheduled from outside a command goes into a **queue**.
5. **Queue default commands** for any mechanism that has nothing running and nothing queued.
6. **Promote the queue.** Queued commands become running commands. Any running command they
   conflict with is interrupted.
7. **Give every running command its turn.** Each one runs from where it last paused until it
   calls `yield()` again or finishes.

Two details explain timings you'll see in the labs:

- **A child scheduled from inside a running command skips the queue** and starts immediately,
  in the middle of step 7.
- **Children get their turn before their parents** in step 7. When a child finishes, its parent
  notices and continues in the same cycle instead of one cycle later.

---

## 4. How a lab starts

`Labs.java` creates all eight labs at startup and binds each one to a NetworkTables flag named
`SchedulerLab/lab1` through `lab8`. The `bind()` method wraps each lab in an outer command:

```java
// Labs.bind(), simplified
Command wrapped =
    Command.noRequirements(co -> {
          m_activeLabs.add(n);   // shows on the Driver Station display
          co.await(lab);         // run the lab itself as a child, and wait for it
          m_activeLabs.remove(n);
          flag.set(false);       // switch the flag back off
        })
        .whenCanceled(() -> { m_activeLabs.remove(n); flag.set(false); })
        .named("Lab" + n);

new Trigger(flag::get).onTrue(wrapped);
```

Here's what happens when you set `lab1` to true in the Sim GUI:

| Cycle | What happens |
|---|---|
| 1 | Step 4 (check triggers): the trigger sees `lab1` change from false to true and queues `Lab1`. Step 6 promotes it. In step 7, `Lab1` runs and calls `co.await(lab)`, which starts `Lab1 body` immediately. `Lab1 body` prints its banner, takes the elevator from `Elevator[IDLE]`, moves it one step, and yields. `Lab1` yields too, waiting for its child. |
| 2 to 200 | Each cycle, `Lab1 body` continues from its `yield()`, moves one step (or counts down its 1 s `wait`), and yields again. |
| 201 | `Lab1 body` reaches its last line and completes. `Lab1` continues in the same cycle, sets the flag back to false, and completes. |
| 202 | Step 5 sees that nothing owns the elevator and queues `Elevator[IDLE]` again. |

While it runs, the command tree looks like this:

```
Lab1                       (requires nothing; started by the trigger)
└── Lab1 body              (requires Elevator)
```

The wrapper also explains two things you'll notice:

- **Several labs can run at once.** The wrappers require nothing, so they never conflict. The
  lab bodies might, though: two labs that both move the elevator will interrupt each other.
- **Setting a flag to false doesn't stop its lab.** `onTrue` only reacts to the change from false
  to true. A lab ends when its body finishes or is canceled.

The labs use a plain `Trigger` rather than the `NetworkButton` class. `NetworkButton` only fires
while a dashboard is connected over the network, and the Sim GUI runs inside the robot program,
so flipping a flag in its NetworkTables window would do nothing.

---

## 5. The labs, one at a time

Start each lab from the Sim GUI and watch the VS Code terminal. The output shown below is what
each lab prints. Numbers such as heights can differ slightly depending on where the previous lab
left the mechanisms.

### Lab 1: Coroutine basics

**Idea:** one ordinary piece of code replaces Commands v2's four methods (`initialize`,
`execute`, `isFinished`, `end`).

```java
while (!m_elevator.atGoal(1.5)) {
  m_elevator.stepToward(1.5);
  co.yield();                 // one step per cycle
}
co.wait(Seconds.of(1));       // pause for 1 s
while (!m_elevator.atGoal(0)) {
  m_elevator.stepToward(0);
  co.yield();
}
```

**What happens:** the elevator rises for 1.5 s (75 cycles), waits 1 s (50 cycles), and lowers for
1.5 s (75 cycles). That's about 200 cycles, all from code that reads top to bottom.

In Commands v2, putting that `while` loop inside `execute()` would have frozen the robot, because
`execute()` had to return every cycle. Here the `yield()` hands control back each pass, so the
loop is safe.

**Try this:**
- Delete the `co.yield();` line in the first loop and build. The build fails with
  ``Missing call to `co.yield()` inside loop``. Put it back.
- Change `Seconds.of(1)` to `Seconds.of(3)` and watch the elevator wait longer at the top.

### Lab 2: Async composition (`fork`, `await`, `awaitAll`, `awaitAny`)

**Idea:** run commands at the same time, or one after another, using plain code.

```java
co.fork(m_wrist.moveTo(30));                              // start it; don't wait
co.await(m_elevator.moveTo(1.2));                         // start it; wait for it
co.awaitAll(m_elevator.moveTo(0.2), m_wrist.moveTo(150)); // wait for both
co.awaitAny(m_wrist.sweep(), Command.waitFor(Seconds.of(2)).named("2s timeout"));
```

**What happens:**
1. `fork` starts the wrist moving and the parent continues to the next line immediately.
2. `await` starts the elevator, so both move at the same time, and the parent pauses until the
   elevator arrives. The wrist only had 60° to go and finished first, so the console prints
   `Current Wrist owners: [Wrist[IDLE]]`. The forked command completed on its own, and the
   wrist's default command took it back.
3. `awaitAll` moves both mechanisms and continues once both are done.
4. `awaitAny` races an endless `sweep()` against a 2-second wait. The wait finishes first, so the
   scheduler cancels the sweep. The wrist stops wherever it was.

**Notice:** the parent (`Lab2 body`) requires **nothing**. Each child owns its mechanism only
while it runs. In Commands v2, a group owned every mechanism it used for its whole run.

**Try this:**
- Change `co.fork(...)` to `co.await(...)`. Now the wrist moves first and the elevator starts
  only after it stops.
- In the `awaitAny`, replace `m_wrist.sweep()` with `m_wrist.moveTo(0)`. The move finishes
  before 2 s, so it wins and the timeout is canceled instead. (The message printed after it
  still says the timeout won, because that line is just a fixed print.)

### Lab 3: Groups and names

**Idea:** groups are built with builders, and every command needs a name. `.withAutomaticName()`
makes one from the members' names.

| Group | Name printed |
|---|---|
| `Command.sequence(elevator.moveTo(1.0), wrist.moveTo(45))` | `Elevator.moveTo(1.0) -> Wrist.moveTo(45.0)` |
| `elevator.moveTo(0.5).alongWith(wrist.moveTo(135))` | `(Elevator.moveTo(0.5) & Wrist.moveTo(135.0))` |
| `wrist.sweep().raceWith(waitFor(1.5 s))` | `(Wrist.sweep \| 1.5s)` |
| `new ParallelGroupBuilder().requiring(elevator.moveTo(0.0)).optional(wrist.sweep())` | `[(Elevator.moveTo(0.0)) * (Wrist.sweep)]` |

**What happens:** each group is awaited in turn.
- The **sequence** raises the elevator, then turns the wrist.
- The **parallel** group moves both at the same time and ends when both are done.
- The **race** ends after 1.5 s because the sweep never finishes on its own.
- The **deadline** group runs until the elevator reaches 0, then cancels the sweep.

These names are what appears in telemetry and the console. In Commands v2 you'd have seen
`SequentialCommandGroup`, which doesn't tell you anything.

**Try this:** replace `.withAutomaticName()` on the sequence with `.named("Raise and tilt")` and
see the new name in the console and in `/Telemetry/SchedulerLab/Elevator/commands`.

### Lab 4: Priorities

**Idea:** priority decides who wins when two commands want the same mechanism.

```
[LAB4] schedule LowHold(p=-10):        SUCCESS
[LAB4] schedule moveTo(1.0) (p=0):     SUCCESS  <- interrupts LowHold (0 >= -10)
[LAB4] schedule HighHold(p=10):        SUCCESS  <- interrupts moveTo (10 >= 0)
[LAB4] schedule moveTo(0.5) (p=0):     REJECTED (outranked by running "HighHold(p=10)")
[LAB4] canceling HighHold; the idle default command takes the elevator back.
[LAB4] idle() doesn't move anything, so the elevator stays at 1.34 m.
```

**What happens:** the lab calls `scheduler.schedule(...)` four times, with pauses in between, and
prints each `ScheduleResult`:

1. `LowHold` (priority −10) takes the elevator from `Elevator[IDLE]`, which has the lowest
   possible priority, and holds it at 0.3 m.
2. `moveTo(1.0)` (priority 0) interrupts `LowHold`, and the elevator heads up.
3. `HighHold` (priority 10) interrupts `moveTo(1.0)` and heads for 1.8 m.
4. `moveTo(0.5)` (priority 0) is **rejected**, because 0 is lower than 10. The result names the
   command that blocked it.
5. The lab cancels `HighHold`. On the next cycle, step 5 of the scheduler sees that nothing owns
   the elevator and starts `Elevator[IDLE]` again. `idle()` doesn't move anything, so the
   elevator stops where it was.

**Look closer:** commands scheduled from inside a running command become its **children**, and
a child's priority counts as the **highest priority among it and its parents**. Because these
four commands are children of `Lab4 body` (priority 0), `LowHold` actually defends itself at
priority 0, not −10. The second command still wins, because equal priority also interrupts. The
results are the same; this is just what's going on underneath.

**Try this:** in `lab4Priorities()`, change `LowHold`'s priority from `-10` to `5` (and its name
to `"LowHold(p=5)"`). Now `moveTo(1.0)` is rejected, outranked by `LowHold`. `HighHold` still
interrupts it, because 10 is higher than 5.

### Lab 5: Scoped bindings

**Idea:** a trigger created inside a command only lasts as long as that command.

```java
new Trigger(m_lab5Inner::get).onTrue(m_wrist.moveTo(170));   // created inside Lab5 body
co.wait(Seconds.of(10));
```

**What happens:** for 10 seconds, setting `SchedulerLab/lab5InnerTrigger` to true moves the wrist
to 170°. Then `Lab5 body` ends. On the next cycle, step 1 of the scheduler sees that the
trigger's scope (the command `Lab5 body`) has ended and removes it. Setting `lab5InnerTrigger`
again does nothing.

The command the trigger starts is also scoped. If the wrist is still moving when the lab ends,
its `moveTo(170)` is canceled.

This is useful for buttons that should only do something during part of a match, for example
inside an autonomous routine or while the intake is out.

**Try this:** set `lab5InnerTrigger` to true, then false, then true again during the 10 seconds.
`onTrue` only fires when the value changes from false to true, so you must switch it back to
false before it can fire again.

### Lab 6: Conflict detection

**Idea:** two commands that need the same mechanism can't run at the same time. Asking for that
is a bug in your code, so WPILib throws an exception the moment you build it.

```
[LAB6] rejected as expected: Commands running in parallel cannot share requirements:
       Elevator.moveTo(1.0) and Elevator.moveTo(0.0) both require Elevator
[LAB6] rejected as expected: Commands running in parallel cannot share requirements:
       Wrist.moveTo(10.0) and Wrist.moveTo(20.0) both require Wrist
```

**What happens:**
1. `Command.parallel(...)` with two elevator commands throws `IllegalArgumentException` when the
   group is built, before anything moves.
2. `co.fork(...)` with two wrist commands throws the same way.
3. A **sequence** of the same two elevator commands is fine, because they run one at a time.

The lab catches the exceptions so it can keep going. In your own code you'd fix the bug instead.
An uncaught exception in a command cancels that command and every command above it, then is
thrown out of `Scheduler.run()`. The scheduler adds the place where the command was scheduled to
the exception's stack trace, which helps you find the problem.

**Try this:** change `Command.parallel` to `Command.sequence` in the first `try` block. The
"UNEXPECTED: group built successfully" message prints, because a sequence is allowed.

### Lab 7: `StateMachine`

**Idea:** describe behavior as states and the transitions between them, instead of writing the
control flow yourself.

```java
StateMachine sm = new StateMachine("IntakeCycle");
State deploying = sm.addState(m_intake.deploy());
State eating    = sm.addState(m_intake.runRollers());
State stowing   = sm.addState(m_intake.stow());
sm.setInitialState(deploying);

deploying.switchTo(eating).whenComplete();                // when deploy() finishes
eating.switchTo(stowing).when(() -> m_lab7GamePiece.get()); // when we "have a game piece"
stowing.exitStateMachine().whenComplete();                // done

co.awaitAny(sm, Command.waitFor(Seconds.of(30)).named("Lab7 30s timeout"));
```

```
DEPLOYING ──deploy() finishes──▶ EATING ──lab7GamePiece becomes true──▶ STOWING ──stow() finishes──▶ exit
```

**What happens:**
1. The intake swings out (DEPLOYING).
2. When it's out, the rollers turn on (EATING). `runRollers()` parks, so it never finishes on
   its own.
3. Set `SchedulerLab/lab7GamePiece` to true. The machine cancels `runRollers()`, whose
   `whenCanceled` hook turns the rollers off, and the intake swings back in (STOWING).
4. When it's stowed, the machine exits and the lab completes.

A state machine is itself a command, built from the same coroutine tools: it forks the current
state's command, checks the transitions every cycle, and yields. Each state's command owns its
mechanisms; the machine requires nothing.

A `when(...)` transition fires when its condition **becomes true** while that state is active.
A condition that's already true the first time it's checked counts as becoming true, so if
`lab7GamePiece` is still true when EATING starts, the rollers stop right away. After a transition
fires, its condition has to go false and then true again before it can fire again. (The lab sets
`lab7GamePiece` back to false when it finishes.)

**Try this:** run the lab and don't touch `lab7GamePiece`. After 30 seconds the timeout wins the
`awaitAny` race and the machine is canceled. Watch `rollersOn` go back to false: canceling the
machine cancels its current state's command, which runs `whenCanceled`.

### Lab 8: Telemetry

**Idea:** the scheduler can tell you everything it's doing, including commands nested inside
other commands.

```
      [EVT] scheduled  Elevator.moveTo(0.6) -> Wrist.moveTo(60.0) -> Wrist.moveTo(90.0)
      [EVT] interrupted Elevator[IDLE] by Elevator.moveTo(0.6) -> Wrist.moveTo(60.0) -> ...
      [EVT] canceled   Elevator[IDLE]
      [EVT] interrupted Wrist[IDLE] by Elevator.moveTo(0.6) -> Wrist.moveTo(60.0) -> ...
      [EVT] canceled   Wrist[IDLE]
      [EVT] scheduled  Elevator.moveTo(0.6)
[LAB8] tree: [Intake[IDLE], Lab8, Lab8 body (child of Lab8),
              Elevator.moveTo(0.6) -> ... (child of Lab8 body),
              Elevator.moveTo(0.6) (child of Elevator.moveTo(0.6) -> ...)]
      [EVT] completed  Elevator.moveTo(0.6)
      [EVT] scheduled  Wrist.moveTo(60.0)
```

**What happens:** the lab turns on the event printer, forks a three-step sequence, and every
25 cycles prints:

- **The command tree:** every running command and its parent.
- **`runId`:** a number that's unique each time a command is scheduled.
- **Timings:** how long the sequence has spent running in total, and how long the last whole
  scheduler cycle took.

The events come from `scheduler.addEventListener(...)` in the `Labs` constructor. Each event is a
record such as `Scheduled`, `Completed`, `Canceled` or `Interrupted`, and the listener uses a
`switch` to print the interesting ones. `Mounted` and `Yielded` fire for every command every
cycle, so they're left out.

**Notice** the second and third events: the sequence interrupted `Wrist[IDLE]` immediately, even
though the wrist doesn't move until the second step. That's the group rule from section 2: a
group owns all its members' mechanisms for its whole run. With `fork` and `await`, as in Lab 2,
the wrist would stay free until a command actually needed it.

The same tree is published to `/Telemetry/SchedulerLab/Scheduler`. AdvantageScope can decode it,
so you can expand it in its sidebar.

**Try this:** set `SchedulerLab/verboseEvents` to true yourself, then run Lab 2. You'll see the
`fork`, `await` and `awaitAny` children being scheduled, completed and canceled.

---

## 6. Common mistakes

| Mistake | What happens | Fix |
|---|---|---|
| A loop without `co.yield()` | Build error: ``Missing call to `co.yield()` inside loop`` | Call `co.yield()` directly inside every loop |
| `Thread.sleep(...)` in a command | The whole robot program freezes for that long | `co.wait(Seconds.of(...))` |
| Ignoring the `ScheduleResult` | A lower-priority command is rejected and you don't know why | Check the result; the rejection names the command that won |
| Expecting a forked command to keep running after its parent ends | The child is canceled with the parent | Make the parent `await` it, or schedule it from somewhere that lives longer |
| Running two commands on the same mechanism in parallel | `IllegalArgumentException` when the group is built | Run them in sequence, or rethink which mechanism each needs |
| No default command on a mechanism | Nothing owns the mechanism when commands end, so nothing stops its motors | `setDefaultCommand(idle())`, with `idle()` overridden to stop the motors on a real robot |
| Cleanup code after a `park()` or endless loop | It never runs, because the command is canceled at its `yield()` | Put it in `.whenCanceled(...)` |
| Calling `co.yield()` or other coroutine methods outside the command they belong to | `IllegalStateException` | Only use the `co` your command body was given |

---

## 7. If you know Commands v2

| Commands v2 | Commands v3 |
|---|---|
| `extends SubsystemBase` | `implements Mechanism` |
| `initialize()`, `execute()`, `isFinished()`, `end()` | One body that loops and calls `co.yield()` |
| `CommandScheduler.getInstance().run()` | `Scheduler.getDefault().run()` |
| Interruptible or not | An integer priority |
| A group owns every subsystem it uses for its whole run | `fork`/`await` children own a mechanism only while they run (groups still own everything) |
| `ScheduleCommand` (start something and forget about it) | Removed: children can't outlive their parents |
| Unnamed groups such as `SequentialCommandGroup` | Every command has a name; groups can generate one |
| `onTrue` bindings last forever | Bindings are scoped to where they were created |
| The framework adds a default command for you | You call `setDefaultCommand(idle())` yourself |

---

## 8. Where to go next

- **Change the labs.** Every "Try this" above is a small edit to `Labs.java` or a mechanism.
  Rerun the simulator after each change.
- **Write your own lab.** Copy one of the `labN...()` methods, give it a new number, add a
  `bind(9, ...)` line and a title in `TITLES`, and set `SchedulerLab/lab9` to true.
- **Read the tests.** `src/test/java` checks the same behavior headlessly, with
  `scheduler.run()` called in a loop instead of `TimedRobot`.
- **Go deeper.** [`WPILib-2027-KB.md`](WPILib-2027-KB.md), section 5, is the detailed reference
  for everything above. The official
  [Commands v3 guide](https://docs.wpilib.org/en/latest/docs/software/commandbased/commands-v3/index.html)
  and [design document](https://github.com/wpilibsuite/allwpilib/blob/main/design-docs/commands-v3.md)
  explain why it was designed this way.
