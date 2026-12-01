package org.wpilib.schedulerlab;

import static org.wpilib.units.Units.Seconds;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import org.wpilib.command3.Command;
import org.wpilib.command3.Coroutine;
import org.wpilib.math.estimator.DifferentialDrivePoseEstimator;
import org.wpilib.math.geometry.Pose2d;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Rotation2d;
import org.wpilib.math.geometry.Rotation3d;
import org.wpilib.math.geometry.Transform3d;
import org.wpilib.math.geometry.Translation2d;
import org.wpilib.math.geometry.Translation3d;
import org.wpilib.networktables.BooleanEntry;
import org.wpilib.networktables.DoubleEntry;
import org.wpilib.networktables.NetworkTable;
import org.wpilib.networktables.NetworkTableInstance;
import org.wpilib.schedulerlab.quest.QuestConfig;
import org.wpilib.schedulerlab.quest.QuestLocalizer;
import org.wpilib.schedulerlab.quest.QuestLocalizer.ResetState;
import org.wpilib.schedulerlab.quest.QuestLocalizer.State;
import org.wpilib.schedulerlab.quest.QuestNavIO;
import org.wpilib.schedulerlab.questsim.SimulatedQuest;
import org.wpilib.schedulerlab.questsim.SlippingDrive;
import org.wpilib.system.Timer;
import org.wpilib.telemetry.TelemetryLoggable;
import org.wpilib.telemetry.TelemetryTable;

/**
 * Labs 9 to 16: using a Quest headset to find out where the robot is. Each is started from a
 * NetworkTables flag, like labs 1 to 8. They work with a real headset, or with a simulated one (set
 * SchedulerLab/questSim to true).
 *
 * <p>With the simulated headset, a lab moves the pretend robot by itself. With a real one, it tells
 * you what to do and waits for you to set SchedulerLab/questNext to true.
 */
public class QuestLabs implements TelemetryLoggable {
  /**
   * Where the headset is on the robot: from the robot's center to the point between the lenses.
   * Measure your own. The simulated headset is mounted here.
   */
  public static final Transform3d ROBOT_TO_QUEST =
      new Transform3d(
          new Translation3d(0.25, 0.10, 0.40), new Rotation3d(0, 0, Math.toRadians(30)));

  private static final Pose2d ORIGIN = new Pose2d();
  private static final double STEP_METERS = 0.03; // per 20 ms loop, so 1.5 m/s
  private static final double STEP_RADIANS = Math.toRadians(3);
  private static final double STEP_TIMEOUT_SECONDS = 120;

  /** How a lab ended. */
  public record Result(boolean ok, String summary) {}

  private final QuestLocalizer m_quest;
  private final SimulatedQuest m_sim;
  private final Map<Integer, Result> m_results = new TreeMap<>();

  private final NetworkTable m_table =
      NetworkTableInstance.getDefault().getTable("SchedulerLab");
  private final BooleanEntry m_simFlag = flag("questSim");
  private final BooleanEntry m_dropoutFlag = flag("questSimDropout");
  private final BooleanEntry m_blindFlag = flag("questSimBlind");
  private final BooleanEntry m_jumpFlag = flag("questSimJump");
  private final BooleanEntry m_next = flag("questNext");
  private final DoubleEntry m_tagX = number("questTagX", 2.0);
  private final DoubleEntry m_tagY = number("questTagY", 0.0);
  private final DoubleEntry m_tagZ = number("questTagZ", 0.5);

  private boolean m_lastDropoutFlag;
  private boolean m_lastBlindFlag;
  private double m_frameRate;
  private double m_rateStart = Timer.getMonotonicTimestamp();
  private long m_rateFrames;

  /**
   * @param labs labs 1 to 8, which own the code that starts a lab from a flag
   * @param port the robot program's NetworkTables port
   */
  public QuestLabs(Labs labs, int port) {
    var io = new QuestNavIO();
    m_quest = new QuestLocalizer(io, QuestConfig.withDefaults(ROBOT_TO_QUEST));
    m_sim = new SimulatedQuest("127.0.0.1", port, ROBOT_TO_QUEST, io.getLibraryVersion());

    labs.bind(9, lab9Connection());
    labs.bind(10, lab10Axes());
    labs.bind(11, lab11MountingOffset());
    labs.bind(12, lab12PoseReset());
    labs.bind(13, lab13Trust());
    labs.bind(14, lab14Drift());
    labs.bind(15, lab15TagDistance());
    labs.bind(16, lab16PoseEstimator());
  }

  private BooleanEntry flag(String name) {
    BooleanEntry entry = m_table.getBooleanTopic(name).getEntry(false);
    entry.set(false);
    return entry;
  }

  private DoubleEntry number(String name, double value) {
    DoubleEntry entry = m_table.getDoubleTopic(name).getEntry(value);
    entry.set(value);
    return entry;
  }

  /** Call once per robot loop, before the scheduler. */
  public void periodic() {
    handleSimFlags();
    m_sim.periodic();
    m_quest.periodic();

    double now = Timer.getMonotonicTimestamp();
    if (now - m_rateStart >= 1.0) {
      m_frameRate = (m_quest.getFrameCount() - m_rateFrames) / (now - m_rateStart);
      m_rateFrames = m_quest.getFrameCount();
      m_rateStart = now;
    }
  }

  private void handleSimFlags() {
    if (m_simFlag.get() && !m_sim.isRunning()) {
      if (m_quest.getIO().isConnected()) {
        System.out.println("[QUEST] a headset is already connected, so questSim stays off.");
        m_simFlag.set(false);
      } else if (m_sim.start()) {
        System.out.println("[QUEST] simulated headset on.");
      } else {
        System.out.println("[QUEST] questSim works only in desktop simulation.");
        m_simFlag.set(false);
      }
    } else if (!m_simFlag.get() && m_sim.isRunning()) {
      m_sim.stop();
      System.out.println("[QUEST] simulated headset off.");
    }

    // Act only when a flag changes, so the flags and lab 13 can both use the faults.
    if (m_dropoutFlag.get() != m_lastDropoutFlag) {
      m_lastDropoutFlag = m_dropoutFlag.get();
      m_sim.setDropout(m_lastDropoutFlag);
    }
    if (m_blindFlag.get() != m_lastBlindFlag) {
      m_lastBlindFlag = m_blindFlag.get();
      m_sim.setBlind(m_lastBlindFlag);
    }
    if (m_jumpFlag.get()) {
      m_jumpFlag.set(false);
      if (m_sim.isRunning()) {
        m_sim.jump();
      }
    }
  }

  public QuestLocalizer getLocalizer() {
    return m_quest;
  }

  public SimulatedQuest getSimulatedQuest() {
    return m_sim;
  }

  /** How a lab ended, if it has been run. */
  public Optional<Result> getResult(int lab) {
    return Optional.ofNullable(m_results.get(lab));
  }

  /** A line for the Driver Station display. */
  public String describe() {
    return m_quest.getState()
        + (m_sim.isRunning() ? " (simulated)" : "")
        + m_quest
            .getRobotPose()
            .map(p -> String.format("  x %.2f  y %.2f m", p.getX(), p.getY()))
            .orElse("");
  }

  @Override
  public void logTo(TelemetryTable table) {
    var io = m_quest.getIO();
    table.log("state", m_quest.getState().toString());
    table.log("reason", m_quest.getReason());
    table.log("simulated", m_sim.isRunning());
    table.log("connected", io.isConnected());
    table.log("tracking", io.isTracking());
    table.log("frameRate", m_frameRate);
    table.log("frameCount", m_quest.getFrameCount());
    if (io.isConnected()) {
      table.log("latencyMs", io.getLatencyMs());
    }
    logInt(table, "batteryPercent", io.getBatteryPercent());
    logInt(table, "trackingLostCount", io.getTrackingLostCount());
    m_quest.getRawQuestPose().ifPresent(p -> table.log("rawPose", p));
    m_quest.getRobotPose().ifPresent(p -> table.log("robotPose", p));
    m_results.forEach((lab, result) -> table.log("lab" + lab + "Result", result.summary()));
  }

  private static void logInt(TelemetryTable table, String name, OptionalInt value) {
    value.ifPresent(v -> table.log(name, v));
  }

  // ---------------------------------------------------------------------------------------------
  // Helpers the labs share
  // ---------------------------------------------------------------------------------------------

  private static void say(int lab, String message) {
    Labs.say(lab, message);
  }

  private void finish(int lab, boolean ok, String summary) {
    m_results.put(lab, new Result(ok, summary));
    say(lab, (ok ? "RESULT: " : "STOPPED: ") + summary);
  }

  /** Waits for a condition. Returns whether it came true in time. */
  private static boolean waitFor(Coroutine co, BooleanSupplier condition, double seconds) {
    co.waitUntil(condition, Seconds.of(seconds));
    return condition.getAsBoolean();
  }

  /** Waits for a headset that is connected and tracking. */
  private boolean headsetReady(Coroutine co, int lab) {
    m_results.remove(lab);
    if (waitFor(co, () -> m_quest.getIO().isConnected() && m_quest.getIO().isTracking(), 5)) {
      return true;
    }
    finish(
        lab,
        false,
        "no headset that is connected and tracking. Connect one, or set questSim to true.");
    return false;
  }

  /** Puts the robot at a known pose and tells the headset, waiting until that is confirmed. */
  private boolean startAt(Coroutine co, int lab, Pose2d pose) {
    if (!headsetReady(co, lab)) {
      return false;
    }
    if (m_sim.isRunning()) {
      m_sim.clearFaults();
      m_sim.placeAt(pose);
      co.wait(Seconds.of(0.2)); // let the headset report the new place
    } else {
      say(lab, "put the robot (or the headset's stand) at your marked starting point and keep it");
      if (!waitForStudent(co, lab, "still")) {
        return false;
      }
    }
    return reset(co, lab, pose);
  }

  private boolean reset(Coroutine co, int lab, Pose2d pose) {
    m_quest.resetPose(new Pose3d(pose));
    waitFor(co, () -> m_quest.getResetState() != ResetState.PENDING, 3);
    if (m_quest.getResetState() == ResetState.SUCCEEDED) {
      return true;
    }
    finish(lab, false, "the pose reset failed: " + m_quest.getResetMessage());
    return false;
  }

  /** Asks the student to do something, and waits for questNext. */
  private boolean waitForStudent(Coroutine co, int lab, String instruction) {
    m_next.set(false);
    say(lab, instruction + ", then set SchedulerLab/questNext to true.");
    boolean done = waitFor(co, m_next::get, STEP_TIMEOUT_SECONDS);
    m_next.set(false);
    if (!done) {
      finish(lab, false, "nobody set questNext, so the lab gave up waiting.");
    }
    return done;
  }

  /** Moves the simulated robot, or asks the student to move the real one. */
  private boolean move(Coroutine co, int lab, String instruction, Pose2d simTarget) {
    if (m_sim.isRunning()) {
      simDrive(co, simTarget);
      co.wait(Seconds.of(0.2));
    } else if (!waitForStudent(co, lab, instruction)) {
      return false;
    }
    if (m_quest.getState() == State.TRUSTED) {
      return true;
    }
    finish(
        lab, false, "the headset stopped being trusted: " + m_quest.getState() + ", " + reason());
    return false;
  }

  private String reason() {
    return m_quest.getReason().isEmpty() ? "no reason given" : m_quest.getReason();
  }

  private void simDrive(Coroutine co, Pose2d target) {
    while (true) {
      Pose2d at = m_sim.getTruePose();
      Translation2d toGo = target.getTranslation().minus(at.getTranslation());
      double turnToGo = target.getRotation().minus(at.getRotation()).getRadians();
      if (toGo.getNorm() < 1e-9 && Math.abs(turnToGo) < 1e-9) {
        return;
      }
      double fraction = Math.min(1, STEP_METERS / Math.max(toGo.getNorm(), 1e-12));
      double turn = Math.copySign(Math.min(Math.abs(turnToGo), STEP_RADIANS), turnToGo);
      m_sim.moveTo(
          new Pose2d(
              at.getTranslation().plus(toGo.times(fraction)),
              at.getRotation().plus(new Rotation2d(turn))));
      co.yield();
    }
  }

  private Pose2d robotPose() {
    return m_quest.getRobotPose().map(Pose3d::toPose2d).orElse(ORIGIN);
  }

  private static Pose2d pose(double x, double y, double degrees) {
    return new Pose2d(x, y, Rotation2d.fromDegrees(degrees));
  }

  private static String show(Pose2d p) {
    return String.format(
        "x %.3f m, y %.3f m, heading %.1f deg",
        p.getX(), p.getY(), p.getRotation().getDegrees());
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 9 — Is the headset there?
  // ---------------------------------------------------------------------------------------------
  private Command lab9Connection() {
    return Command.noRequirements(
            co -> {
              Labs.banner(9, "Headset connection",
                  "Connected means frames are arriving. Tracking means the headset knows where it",
                  "is. Tracking keeps its last value when frames stop, so always check both.");
              if (!headsetReady(co, 9)) {
                return;
              }
              long before = m_quest.getFrameCount();
              double start = Timer.getMonotonicTimestamp();
              co.wait(Seconds.of(2));
              double rate =
                  (m_quest.getFrameCount() - before) / (Timer.getMonotonicTimestamp() - start);
              var io = m_quest.getIO();
              say(9, "app version " + io.getAppVersion() + ", library " + io.getLibraryVersion());
              say(9, String.format("latency %.0f ms, battery %s%%, tracking lost %s times",
                  io.getLatencyMs(), text(io.getBatteryPercent()), text(io.getTrackingLostCount())));
              if (m_sim.isRunning()) {
                say(9, "the simulated headset sends one frame per loop, about 50 per second.");
              }
              finish(9, io.isConnected() && io.isTracking() && rate > 0,
                  String.format("%.0f frames per second, state %s", rate, m_quest.getState()));
            })
        .named("Lab9 body");
  }

  private static String text(OptionalInt value) {
    return value.isPresent() ? Integer.toString(value.getAsInt()) : "?";
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 10 — Axes
  // ---------------------------------------------------------------------------------------------
  private Command lab10Axes() {
    return Command.noRequirements(
            co -> {
              Labs.banner(10, "Axes",
                  "X points forward from where you reset, Y points left, and a positive heading is",
                  "counterclockwise. They don't turn with the robot.");
              if (!startAt(co, 10, ORIGIN)) {
                return;
              }
              if (!move(co, 10, "slide it 1 m forward", pose(1, 0, 0))) {
                return;
              }
              Pose2d forward = robotPose();
              say(10, "after 1 m forward:            " + show(forward));
              if (!move(co, 10, "slide it 1 m to its left", pose(1, 1, 0))) {
                return;
              }
              Pose2d left = robotPose();
              say(10, "then 1 m left:                " + show(left));
              if (!move(co, 10, "turn it 90 degrees counterclockwise", pose(1, 1, 90))) {
                return;
              }
              Pose2d turned = robotPose();
              say(10, "then 90 deg counterclockwise: " + show(turned));
              double dx = forward.getX();
              double dy = left.getY() - forward.getY();
              double turn = turned.getRotation().minus(left.getRotation()).getDegrees();
              finish(10, true,
                  String.format("forward +X %.3f m, left +Y %.3f m, turn %.1f deg", dx, dy, turn));
            })
        .named("Lab10 body");
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 11 — The headset isn't at the robot's center
  // ---------------------------------------------------------------------------------------------
  private Command lab11MountingOffset() {
    return Command.noRequirements(
            co -> {
              Labs.banner(11, "Mounting offset",
                  "Turn the robot in place and the headset moves in a circle. Taking away the",
                  "mounting offset (ROBOT_TO_QUEST) leaves the robot's center, which stays put.",
                  "If the center moves too, the offset is wrong.");
              if (!startAt(co, 11, ORIGIN)) {
                return;
              }
              Pose3d rawStart = m_quest.getRawQuestPose().orElseThrow();
              double rawMax = 0;
              double robotMax = 0;
              for (int degrees = 90; degrees <= 360; degrees += 90) {
                co.yield();
                if (!move(co, 11, "turn it in place to " + degrees + " degrees (counterclockwise)",
                    pose(0, 0, degrees))) {
                  return;
                }
                Pose3d raw = m_quest.getRawQuestPose().orElseThrow();
                double rawMoved = raw.getTranslation().getDistance(rawStart.getTranslation());
                double robotMoved = robotPose().getTranslation().getNorm();
                rawMax = Math.max(rawMax, rawMoved);
                robotMax = Math.max(robotMax, robotMoved);
                say(11, String.format("at %3d deg: headset moved %.3f m, robot center %.3f m",
                    degrees, rawMoved, robotMoved));
              }
              finish(11, true, String.format(
                  "headset moved up to %.3f m, robot center up to %.3f m", rawMax, robotMax));
            })
        .named("Lab11 body");
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 12 — Pose reset
  // ---------------------------------------------------------------------------------------------
  private Command lab12PoseReset() {
    return Command.noRequirements(
            co -> {
              Labs.banner(12, "Pose reset",
                  "The headset only knows how far it has moved. A reset tells it where the robot",
                  "is. It's a request: the headset answers, and nothing is trusted until a new",
                  "frame near the requested pose proves it worked.");
              if (!startAt(co, 12, ORIGIN)) {
                return;
              }
              say(12, "reset to the origin:  " + show(robotPose()));
              Pose2d target = pose(3, -2, 90);
              double sent = Timer.getMonotonicTimestamp();
              if (!reset(co, 12, target)) {
                return;
              }
              double took = Timer.getMonotonicTimestamp() - sent;
              Pose2d now = robotPose();
              say(12, "asked for:            " + show(target));
              say(12, "the robot is now at:  " + show(now));
              double error = now.getTranslation().getDistance(target.getTranslation());
              if (m_sim.isRunning()) {
                m_sim.setRefuseResets(true);
                m_quest.resetPose(new Pose3d());
                waitFor(co, () -> m_quest.getResetState() != ResetState.PENDING, 3);
                m_sim.setRefuseResets(false);
                say(12, "a refused reset: " + m_quest.getResetState() + " (\""
                    + m_quest.getResetMessage() + "\"), state " + m_quest.getState());
              }
              finish(12, true, String.format(
                  "confirmed in %.0f ms, %.3f m from the requested pose", took * 1000, error));
            })
        .whenCanceled(this::clearSimFaults)
        .named("Lab12 body");
  }

  private void clearSimFaults() {
    if (m_sim.isRunning()) {
      m_sim.clearFaults();
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 13 — When not to believe it
  // ---------------------------------------------------------------------------------------------
  private Command lab13Trust() {
    return Command.noRequirements(
            co -> {
              Labs.banner(13, "Trust",
                  "A wrong pose is worse than none. After a disconnect, lost tracking or a jump, the",
                  "headset might be back but in the wrong place, so nothing is passed on until the",
                  "next pose reset.");
              if (!startAt(co, 13, ORIGIN)) {
                return;
              }
              if (!m_sim.isRunning()) {
                watchTrust(co);
                return;
              }
              boolean ok =
                  fault(co, "frames stop (cable out)", () -> m_sim.setDropout(true))
                      && fault(co, "tracking lost (cameras covered)", () -> m_sim.setBlind(true))
                      && fault(co, "the pose jumps 1 m", m_sim::jump);
              if (ok) {
                finish(13, true, "all three faults were caught");
              }
            })
        .whenCanceled(this::clearSimFaults)
        .named("Lab13 body");
  }

  /** Causes a fault, checks that it's caught, clears it, and resets the pose. */
  private boolean fault(Coroutine co, String what, Runnable cause) {
    double start = Timer.getMonotonicTimestamp();
    cause.run();
    boolean caught = waitFor(co, () -> m_quest.getState() != State.TRUSTED, 2);
    double took = Timer.getMonotonicTimestamp() - start;
    if (!caught) {
      m_sim.clearFaults();
      finish(13, false, what + " was NOT caught");
      return false;
    }
    say(13, String.format("%s: %s after %.0f ms", what, m_quest.getState(), took * 1000));
    m_sim.clearFaults();
    waitFor(co, () -> m_quest.getState() == State.NEEDS_RESET, 2);
    say(13, "   it comes back as " + m_quest.getState() + " (" + reason() + ")");
    if (!reset(co, 13, ORIGIN)) {
      return false;
    }
    say(13, "   after a pose reset: " + m_quest.getState());
    return true;
  }

  /** With a real headset, reports every change for 30 seconds. */
  private void watchTrust(Coroutine co) {
    say(13, "for 30 s: cover the cameras, unplug it, or move it while covered. Watch the state.");
    double end = Timer.getMonotonicTimestamp() + 30;
    State last = m_quest.getState();
    int changes = 0;
    while (Timer.getMonotonicTimestamp() < end) {
      State state = m_quest.getState();
      if (state != last) {
        last = state;
        changes++;
        say(13, state + (reason().equals("no reason given") ? "" : ": " + reason()));
      }
      co.yield();
    }
    finish(13, true, changes + " state changes; it ended " + m_quest.getState());
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 14 — Drift
  // ---------------------------------------------------------------------------------------------
  private Command lab14Drift() {
    return Command.noRequirements(
            co -> {
              Labs.banner(14, "Drift around a loop",
                  "Go around a 1 m square and come back to exactly the same spot. Whatever the",
                  "headset says is left over is its error. Do it 5 times and write each one down.");
              if (!startAt(co, 14, ORIGIN)) {
                return;
              }
              Pose2d[] corners = {pose(1, 0, 0), pose(1, 1, 0), pose(0, 1, 0), pose(0, 0, 0)};
              String[] steps = {
                "carry it 1 m forward", "carry it 1 m left", "carry it 1 m back",
                "carry it 1 m right, to exactly where it started"
              };
              for (int i = 0; i < corners.length; i++) {
                co.yield();
                if (!move(co, 14, steps[i], corners[i])) {
                  return;
                }
                say(14, "corner " + (i + 1) + ": " + show(robotPose()));
              }
              Pose2d end = robotPose();
              double error = end.getTranslation().getNorm();
              if (m_sim.isRunning()) {
                say(14, String.format(
                    "the simulated headset drifts %.0f cm per meter, so expect %.1f cm.",
                    SimulatedQuest.DRIFT_PER_METER * 100, SimulatedQuest.DRIFT_PER_METER * 400));
              }
              finish(14, true, String.format("after about 4 m: %.1f cm and %.1f deg of error",
                  error * 100, Math.abs(end.getRotation().getDegrees())));
            })
        .named("Lab14 body");
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 15 — Distance to a tag
  // ---------------------------------------------------------------------------------------------
  private Command lab15TagDistance() {
    return Command.noRequirements(
            co -> {
              Labs.banner(15, "Distance to a tag",
                  "The headset doesn't send tag distances. But if you know where the tag is, the",
                  "distance is the length of the line from the headset's pose to it. Measure the",
                  "tag's center from your starting point and set questTagX, questTagY, questTagZ.");
              if (!startAt(co, 15, ORIGIN)) {
                return;
              }
              var tag = new Translation3d(m_tagX.get(), m_tagY.get(), m_tagZ.get());
              say(15, String.format("tag at x %.2f, y %.2f, z %.2f m from the starting point",
                  tag.getX(), tag.getY(), tag.getZ()));
              double worst = 0;
              double measured = 0;
              for (double x : new double[] {0.0, 0.5, 1.0}) {
                co.yield();
                if (!move(co, 15, String.format("put it %.1f m forward of the start", x),
                    pose(x, 0, 0))) {
                  return;
                }
                Pose3d headset = m_quest.getRawQuestPose().orElseThrow();
                measured = headset.getTranslation().getDistance(tag);
                if (m_sim.isRunning()) {
                  double actual = m_sim.getTrueHeadsetPose().getTranslation().getDistance(tag);
                  worst = Math.max(worst, Math.abs(measured - actual));
                  say(15, String.format("%.1f m forward: measured %.3f m, really %.3f m",
                      x, measured, actual));
                } else {
                  say(15, String.format(
                      "%.1f m forward: %.3f m from the lenses to the tag. Check with a tape.",
                      x, measured));
                }
              }
              finish(15, true, m_sim.isRunning()
                  ? String.format("worst error %.1f cm", worst * 100)
                  : String.format("last distance %.3f m", measured));
            })
        .named("Lab15 body");
  }

  // ---------------------------------------------------------------------------------------------
  // Lab 16 — Feeding a pose estimator (what the robot code will do)
  // ---------------------------------------------------------------------------------------------
  private Command lab16PoseEstimator() {
    return Command.noRequirements(
            co -> {
              Labs.banner(16, "Feeding a pose estimator",
                  "Two estimators get the same wheels, which slip 10%. One also gets the Quest,",
                  "through the one line the robot code will use:",
                  "    quest.addMeasurements(estimator::addVisionMeasurement);");
              if (!m_sim.isRunning()) {
                m_results.remove(16);
                finish(16, false, "this lab needs the simulated headset. Set questSim to true.");
                return;
              }

              var trap = newEstimator();
              trap.addVisionMeasurement(
                  pose(5, 5, 0), Timer.getMonotonicTimestamp(),
                  QuestConfig.withDefaults(ROBOT_TO_QUEST).stdDevs());
              say(16, "a trap: with no odometry yet, a measurement at (5, 5) is silently ignored: "
                  + show(trap.getEstimatedPosition()));

              if (!startAt(co, 16, ORIGIN)) {
                return;
              }
              var drive = new SlippingDrive(ORIGIN);
              var wheelsOnly = newEstimator();
              var withQuest = newEstimator();
              m_quest.addMeasurements((p, t, s) -> {}); // throw away any from before the start

              for (int i = 0; i < 260; i++) {
                if (i < 120) {
                  drive.forward(0.025); // 3 m
                } else if (i < 150) {
                  drive.turn(Math.toRadians(3)); // 90 degrees
                } else if (i < 230) {
                  drive.forward(0.025); // 2 m
                } // then stand still
                m_sim.moveTo(drive.getTruePose());
                co.yield();
                double now = Timer.getMonotonicTimestamp();
                wheelsOnly.updateWithTime(now, drive.getGyro(), drive.getLeft(), drive.getRight());
                withQuest.updateWithTime(now, drive.getGyro(), drive.getLeft(), drive.getRight());
                m_quest.addMeasurements(withQuest::addVisionMeasurement);
              }

              Pose2d truth = drive.getTruePose();
              double wheelError = error(wheelsOnly, truth);
              double questError = error(withQuest, truth);
              say(16, "really at:        " + show(truth));
              say(16, "wheels only:      " + show(wheelsOnly.getEstimatedPosition()));
              say(16, "wheels and Quest: " + show(withQuest.getEstimatedPosition()));
              if (m_quest.getState() != State.TRUSTED) {
                finish(16, false, "the headset stopped being trusted: " + reason());
                return;
              }
              finish(16, true, String.format(
                  "wheels only %.1f cm off, wheels and Quest %.1f cm off",
                  wheelError * 100, questError * 100));
            })
        .named("Lab16 body");
  }

  private static DifferentialDrivePoseEstimator newEstimator() {
    return new DifferentialDrivePoseEstimator(new Rotation2d(), 0, 0, ORIGIN);
  }

  private static double error(DifferentialDrivePoseEstimator estimator, Pose2d truth) {
    return estimator.getEstimatedPosition().getTranslation().getDistance(truth.getTranslation());
  }
}
