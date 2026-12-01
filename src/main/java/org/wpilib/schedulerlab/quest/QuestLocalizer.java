package org.wpilib.schedulerlab.quest;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.function.DoubleSupplier;
import org.wpilib.math.geometry.Pose2d;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Transform3d;
import org.wpilib.system.Timer;

/**
 * Turns Quest headset poses into robot poses a pose estimator can use, and decides when they can be
 * trusted. It depends only on WPILib and QuestNav, so this package can be copied into a robot
 * project.
 *
 * <pre>{@code
 * QuestLocalizer quest =
 *     new QuestLocalizer(new QuestNavIO(), QuestConfig.withDefaults(ROBOT_TO_QUEST));
 *
 * // once, when the robot's pose is known:
 * quest.resetPose(new Pose3d(startingPose));
 *
 * // every loop:
 * quest.periodic();
 * quest.addMeasurements(drive::addVisionMeasurement);
 * }</pre>
 *
 * <p>Nothing is passed on until a pose reset has been confirmed, or after the headset disconnects,
 * loses tracking, or jumps. In those cases the state is {@link State#NEEDS_RESET} (once the headset
 * is back) until {@link #resetPose} is called again.
 */
public class QuestLocalizer {
  /** Whether measurements can be trusted, and if not, why. */
  public enum State {
    /** No frames are arriving. */
    DISCONNECTED,
    /** Frames are arriving, but the headset doesn't know where it is. */
    NOT_TRACKING,
    /** The newest usable frame is too old. */
    STALE,
    /** The headset is working, but its pose can't be related to the robot's until a reset. */
    NEEDS_RESET,
    /** Measurements are passed on. */
    TRUSTED
  }

  /** What became of the last {@link #resetPose} call. */
  public enum ResetState {
    NONE,
    PENDING,
    SUCCEEDED,
    FAILED
  }

  private record Measurement(Pose2d pose, double timestamp) {}

  /** Limits memory if nobody calls addMeasurements. More than a second's worth of frames. */
  static final int MAX_QUEUED = 200;

  /** A frame this far in the future means the clocks disagree. */
  private static final double MAX_FUTURE_SECONDS = 0.1;

  private final QuestIO m_io;
  private final QuestConfig m_config;
  private final DoubleSupplier m_clock;
  private final Transform3d m_questToRobot;
  private final Deque<Measurement> m_queue = new ArrayDeque<>();

  private State m_state = State.DISCONNECTED;
  private String m_reason = "waiting for a pose reset";
  private boolean m_needsReset = true;

  // The last frame that passed the checks, used to spot jumps and frames out of order.
  private Pose3d m_lastPose;
  private double m_lastTimestamp = Double.NEGATIVE_INFINITY;
  private Pose3d m_rawPose;
  private long m_frameCount;

  private ResetState m_resetState = ResetState.NONE;
  private String m_resetMessage = "";
  private int m_resetId;
  private Pose3d m_resetTarget;
  private double m_resetSentAt;
  private double m_resetAcknowledgedAt;
  private boolean m_resetAcknowledged;

  public QuestLocalizer(QuestIO io, QuestConfig config) {
    this(io, config, Timer::getMonotonicTimestamp);
  }

  /** For tests, which supply their own clock. */
  QuestLocalizer(QuestIO io, QuestConfig config, DoubleSupplier clock) {
    m_io = io;
    m_config = config;
    m_clock = clock;
    m_questToRobot = config.robotToQuest().inverse();
  }

  /** Call once per robot loop. */
  public void periodic() {
    double now = m_clock.getAsDouble();
    m_io.periodic();

    for (QuestIO.Reply reply : m_io.readReplies()) {
      handleReply(reply, now);
    }
    for (QuestIO.Frame frame : m_io.readFrames()) {
      m_frameCount++;
      handleFrame(frame, now);
    }

    if (!m_io.isConnected()) {
      loseTrust("the headset disconnected");
    } else if (!m_io.isTracking()) {
      loseTrust("the headset lost tracking");
    }

    if (m_resetState == ResetState.PENDING
        && now - m_resetSentAt > m_config.resetTimeoutSeconds()) {
      failReset(
          m_resetAcknowledged
              ? "the headset accepted the reset but didn't move to the new pose"
              : "the headset didn't answer");
    }

    m_state = computeState(now);
    if (m_state != State.TRUSTED) {
      m_queue.clear();
    }
  }

  private State computeState(double now) {
    if (!m_io.isConnected()) {
      return State.DISCONNECTED;
    }
    if (!m_io.isTracking()) {
      return State.NOT_TRACKING;
    }
    if (now - m_lastTimestamp > m_config.maxFrameAgeSeconds()) {
      return State.STALE;
    }
    return m_needsReset ? State.NEEDS_RESET : State.TRUSTED;
  }

  private void handleFrame(QuestIO.Frame frame, double now) {
    Pose3d pose = frame.questPose();
    if (!isFinite(pose) || !Double.isFinite(frame.timestampSeconds())) {
      return;
    }
    m_rawPose = pose;

    if (!frame.tracking()) {
      loseTrust("the headset lost tracking");
      return;
    }

    double age = now - frame.timestampSeconds();
    if (age > m_config.maxFrameAgeSeconds()
        || age < -MAX_FUTURE_SECONDS
        || frame.timestampSeconds() <= m_lastTimestamp) {
      return;
    }

    boolean confirmsReset =
        m_resetState == ResetState.PENDING
            && m_resetAcknowledged
            // Captured after the headset's answer arrived, so it can't be from before the reset.
            && frame.timestampSeconds() > m_resetAcknowledgedAt
            && distance(pose, m_resetTarget) <= m_config.resetToleranceMeters()
            && turn(pose, m_resetTarget) <= m_config.maxTurnRadians();

    if (confirmsReset) {
      m_resetState = ResetState.SUCCEEDED;
      m_needsReset = false;
      m_reason = "";
    } else if (m_resetState != ResetState.PENDING && m_lastPose != null) {
      // While a reset is pending the pose is expected to jump.
      double jump = distance(pose, m_lastPose);
      double turned = turn(pose, m_lastPose);
      if (jump > m_config.maxJumpMeters()) {
        loseTrust(String.format("the pose jumped %.2f m", jump));
      } else if (turned > m_config.maxTurnRadians()) {
        loseTrust(String.format("the heading jumped %.0f degrees", Math.toDegrees(turned)));
      }
    }

    m_lastPose = pose;
    m_lastTimestamp = frame.timestampSeconds();

    if (!m_needsReset) {
      if (m_queue.size() >= MAX_QUEUED) {
        m_queue.removeFirst();
      }
      m_queue.addLast(new Measurement(toRobot(pose).toPose2d(), frame.timestampSeconds()));
    }
  }

  private void handleReply(QuestIO.Reply reply, double now) {
    // Ignore answers to older requests: an answer from before a restart can still be on
    // NetworkTables.
    if (m_resetState != ResetState.PENDING || reply.id() != m_resetId) {
      return;
    }
    if (reply.success()) {
      m_resetAcknowledged = true;
      m_resetAcknowledgedAt = now;
    } else {
      failReset(reply.message());
    }
  }

  private void failReset(String message) {
    m_resetState = ResetState.FAILED;
    m_resetMessage = message;
  }

  private void loseTrust(String reason) {
    m_queue.clear();
    m_lastPose = null;
    if (m_resetState == ResetState.PENDING) {
      failReset(reason);
    }
    if (!m_needsReset) {
      m_needsReset = true;
      m_reason = reason;
    }
  }

  /**
   * Tells the headset where the robot is. The robot should be still. Nothing is passed on until the
   * headset confirms it: check {@link #getResetState}.
   *
   * @param robotPose the robot's pose
   * @return false if the headset isn't connected and tracking, so nothing was sent
   */
  public boolean resetPose(Pose3d robotPose) {
    m_queue.clear();
    m_needsReset = true;
    m_reason = "waiting for a pose reset";
    if (!m_io.isConnected() || !m_io.isTracking()) {
      failReset("the headset isn't connected and tracking");
      return false;
    }
    m_resetTarget = robotPose.transformBy(m_config.robotToQuest());
    m_resetId = m_io.sendPose(m_resetTarget);
    m_resetSentAt = m_clock.getAsDouble();
    m_resetAcknowledged = false;
    m_resetMessage = "";
    m_resetState = ResetState.PENDING;
    return true;
  }

  /**
   * Passes on every trusted measurement since the last call, oldest first. Passes on nothing unless
   * the state is {@link State#TRUSTED}.
   */
  public void addMeasurements(QuestMeasurementConsumer consumer) {
    while (!m_queue.isEmpty()) {
      Measurement m = m_queue.removeFirst();
      consumer.accept(m.pose(), m.timestamp(), m_config.stdDevs());
    }
  }

  public State getState() {
    return m_state;
  }

  /** Why measurements aren't trusted, or an empty string if they are. */
  public String getReason() {
    return m_needsReset ? m_reason : "";
  }

  public ResetState getResetState() {
    return m_resetState;
  }

  /** Why the last reset failed, or an empty string. */
  public String getResetMessage() {
    return m_resetState == ResetState.FAILED ? m_resetMessage : "";
  }

  /** The robot's latest pose. Empty unless the state is {@link State#TRUSTED}. */
  public Optional<Pose3d> getRobotPose() {
    return m_state == State.TRUSTED ? Optional.of(toRobot(m_lastPose)) : Optional.empty();
  }

  /** The headset's latest pose, trusted or not. For display only. */
  public Optional<Pose3d> getRawQuestPose() {
    return Optional.ofNullable(m_rawPose);
  }

  /** How many frames have arrived, good or bad. */
  public long getFrameCount() {
    return m_frameCount;
  }

  /** Battery, latency, versions and other details. */
  public QuestIO getIO() {
    return m_io;
  }

  private Pose3d toRobot(Pose3d questPose) {
    return questPose.transformBy(m_questToRobot);
  }

  private static double distance(Pose3d a, Pose3d b) {
    return a.getTranslation().getDistance(b.getTranslation());
  }

  /**
   * The smallest angle between two rotations. A quaternion and its negative are the same rotation,
   * and a turning headset switches between them, so the sign of the dot product is ignored.
   */
  private static double turn(Pose3d a, Pose3d b) {
    double dot =
        a.getRotation().getQuaternion().normalize().dot(b.getRotation().getQuaternion().normalize());
    return 2 * Math.acos(Math.min(1.0, Math.abs(dot)));
  }

  private static boolean isFinite(Pose3d pose) {
    var q = pose.getRotation().getQuaternion();
    return Double.isFinite(pose.getX())
        && Double.isFinite(pose.getY())
        && Double.isFinite(pose.getZ())
        && Double.isFinite(q.getW())
        && Double.isFinite(q.getX())
        && Double.isFinite(q.getY())
        && Double.isFinite(q.getZ());
  }
}
