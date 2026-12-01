package org.wpilib.schedulerlab.quest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.wpilib.math.geometry.Pose2d;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Quaternion;
import org.wpilib.math.geometry.Rotation3d;
import org.wpilib.math.geometry.Transform3d;
import org.wpilib.math.geometry.Translation3d;
import org.wpilib.schedulerlab.quest.QuestLocalizer.ResetState;
import org.wpilib.schedulerlab.quest.QuestLocalizer.State;

/** Every state, transition and rejection, with a fake headset and a clock the test controls. */
class QuestLocalizerTest {
  private static final Transform3d MOUNT =
      new Transform3d(
          new Translation3d(0.25, 0.10, 0.40), new Rotation3d(0, 0, Math.toRadians(30)));

  /** A headset the test plays by hand. */
  private static class FakeHeadset implements QuestIO {
    boolean connected = true;
    boolean tracking = true;
    List<Frame> frames = new ArrayList<>();
    List<Reply> replies = new ArrayList<>();
    List<Pose3d> sent = new ArrayList<>();

    @Override
    public void periodic() {}

    @Override
    public boolean isConnected() {
      return connected;
    }

    @Override
    public boolean isTracking() {
      return tracking;
    }

    @Override
    public List<Frame> readFrames() {
      var out = List.copyOf(frames);
      frames.clear();
      return out;
    }

    @Override
    public List<Reply> readReplies() {
      var out = List.copyOf(replies);
      replies.clear();
      return out;
    }

    @Override
    public int sendPose(Pose3d pose) {
      sent.add(pose);
      return sent.size();
    }

    @Override
    public double getLatencyMs() {
      return 0;
    }

    @Override
    public OptionalInt getBatteryPercent() {
      return OptionalInt.empty();
    }

    @Override
    public OptionalInt getTrackingLostCount() {
      return OptionalInt.empty();
    }

    @Override
    public String getAppVersion() {
      return "";
    }

    @Override
    public String getLibraryVersion() {
      return "";
    }
  }

  private double now = 100;
  private final FakeHeadset headset = new FakeHeadset();
  private final QuestConfig config = QuestConfig.withDefaults(MOUNT);
  private final QuestLocalizer quest = new QuestLocalizer(headset, config, () -> now);

  private static Pose3d robotAt(double x, double y, double degrees) {
    return new Pose3d(x, y, 0, new Rotation3d(0, 0, Math.toRadians(degrees)));
  }

  private static Pose3d headsetFor(Pose3d robot) {
    return robot.transformBy(MOUNT);
  }

  private void frame(Pose3d questPose) {
    headset.frames.add(new QuestIO.Frame(questPose, now, true));
  }

  /** One 20 ms loop with one frame, the robot being at the given pose. */
  private void loop(Pose3d robot) {
    now += 0.02;
    frame(headsetFor(robot));
    quest.periodic();
  }

  private void becomeTrusted() {
    loop(robotAt(0, 0, 0));
    assertTrue(quest.resetPose(robotAt(0, 0, 0)));
    now += 0.02;
    headset.replies.add(new QuestIO.Reply(headset.sent.size(), true, ""));
    quest.periodic();
    loop(robotAt(0, 0, 0));
    assertEquals(State.TRUSTED, quest.getState());
    drain();
  }

  private List<Pose2d> drain() {
    List<Pose2d> out = new ArrayList<>();
    quest.addMeasurements((p, t, s) -> out.add(p));
    return out;
  }

  private void assertUntrusted(State expected) {
    assertEquals(expected, quest.getState());
    assertTrue(drain().isEmpty(), "nothing may be passed on in state " + expected);
    assertTrue(quest.getRobotPose().isEmpty());
  }

  // ---- states ----

  @Test
  void noHeadsetIsDisconnectedAndHarmless() {
    headset.connected = false;
    headset.tracking = false;
    for (int i = 0; i < 10; i++) {
      quest.periodic();
    }
    assertUntrusted(State.DISCONNECTED);
    assertTrue(quest.getRawQuestPose().isEmpty());
    assertFalse(quest.resetPose(robotAt(0, 0, 0)), "nothing to send a reset to");
    assertTrue(headset.sent.isEmpty());
    assertEquals(ResetState.FAILED, quest.getResetState());
  }

  @Test
  void needsResetBeforeTheFirstReset() {
    loop(robotAt(0, 0, 0));
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void connectedButNotTracking() {
    headset.tracking = false;
    headset.frames.add(new QuestIO.Frame(new Pose3d(), now, false));
    quest.periodic();
    assertUntrusted(State.NOT_TRACKING);
  }

  @Test
  void trackingStaysTrueAfterFramesStopButDisconnectWins() {
    becomeTrusted();
    headset.connected = false; // frames stopped; QuestNav still says tracking = true
    now += 0.2;
    quest.periodic();
    assertUntrusted(State.DISCONNECTED);
  }

  @Test
  void oldFramesAreStale() {
    becomeTrusted();
    now += 0.3;
    headset.frames.add(new QuestIO.Frame(headsetFor(robotAt(0.1, 0, 0)), now - 0.26, true));
    quest.periodic();
    assertUntrusted(State.STALE);
  }

  @Test
  void disconnectRequiresANewReset() {
    becomeTrusted();
    headset.connected = false;
    quest.periodic();
    headset.connected = true;
    loop(robotAt(0, 0, 0));
    assertUntrusted(State.NEEDS_RESET);
    becomeTrusted();
  }

  @Test
  void trackingLossRequiresANewReset() {
    becomeTrusted();
    headset.tracking = false;
    now += 0.02;
    headset.frames.add(new QuestIO.Frame(headsetFor(robotAt(0, 0, 0)), now, false));
    quest.periodic();
    assertUntrusted(State.NOT_TRACKING);
    headset.tracking = true;
    loop(robotAt(0, 0, 0));
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void briefTrackingLossBetweenTwoLoopsIsNotMissed() {
    becomeTrusted();
    now += 0.02;
    headset.frames.add(new QuestIO.Frame(headsetFor(robotAt(0, 0, 0)), now - 0.01, false));
    frame(headsetFor(robotAt(0, 0, 0)));
    quest.periodic(); // isTracking() is already true again
    assertUntrusted(State.NEEDS_RESET);
  }

  // ---- jumps ----

  @Test
  void positionJumpIsCaught() {
    becomeTrusted();
    loop(robotAt(0.49, 0, 0));
    assertEquals(State.TRUSTED, quest.getState());
    drain();
    loop(robotAt(1.00, 0, 0)); // 0.51 m in one frame
    assertUntrusted(State.NEEDS_RESET);
    assertTrue(quest.getReason().contains("0.51 m"), quest.getReason());
  }

  @Test
  void headingJumpIsCaught() {
    becomeTrusted();
    now += 0.02;
    Pose3d start = headsetFor(robotAt(0, 0, 0));
    Pose3d turned =
        new Pose3d(
            start.getTranslation(),
            start.getRotation().rotateBy(new Rotation3d(0, 0, Math.toRadians(50))));
    frame(turned);
    quest.periodic();
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void jumpStaysCaughtOnTheNextGoodFrame() {
    becomeTrusted();
    loop(robotAt(2, 0, 0));
    loop(robotAt(2, 0, 0));
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void fastDrivingIsNotAJump() {
    becomeTrusted();
    for (int i = 1; i <= 50; i++) {
      loop(robotAt(i * 0.1, 0, i * 10)); // 5 m/s while spinning 500 deg/s
    }
    assertEquals(State.TRUSTED, quest.getState());
    assertEquals(50, drain().size());
  }

  /** A quaternion and its negative are the same rotation. A headset can switch between them. */
  @Test
  void sameRotationWrittenTheOtherWayIsNotAJump() {
    becomeTrusted();
    now += 0.02;
    Pose3d pose = headsetFor(robotAt(0, 0, 3));
    Quaternion q = pose.getRotation().getQuaternion();
    Quaternion negative = new Quaternion(-q.getW(), -q.getX(), -q.getY(), -q.getZ());
    frame(new Pose3d(pose.getTranslation(), new Rotation3d(negative)));
    quest.periodic();
    assertEquals(State.TRUSTED, quest.getState(), quest.getReason());
  }

  // ---- mounting offset ----

  @Test
  void headsetPoseBecomesRobotPose() {
    becomeTrusted();
    for (int i = 1; i <= 10; i++) {
      loop(robotAt(i * 0.2, i * -0.1, i * 9));
    }
    List<Pose2d> poses = drain();
    Pose2d last = poses.get(poses.size() - 1);
    assertEquals(2.0, last.getX(), 1e-9);
    assertEquals(-1.0, last.getY(), 1e-9);
    assertEquals(90, last.getRotation().getDegrees(), 1e-9);
    assertEquals(2.0, quest.getRobotPose().orElseThrow().getX(), 1e-9);
  }

  @Test
  void turningInPlaceDoesNotMoveTheRobot() {
    becomeTrusted();
    for (int degrees = 10; degrees <= 360; degrees += 10) {
      loop(robotAt(0, 0, degrees));
      Pose3d robot = quest.getRobotPose().orElseThrow();
      assertEquals(0, robot.getTranslation().getNorm(), 1e-9);
      assertEquals(
          Math.hypot(0.25, 0.10),
          quest.getRawQuestPose().orElseThrow().getTranslation().toTranslation2d().getNorm(),
          1e-9,
          "the headset itself moves in a circle");
    }
  }

  @Test
  void resetSendsTheHeadsetPoseNotTheRobotPose() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(1, 2, 90));
    Pose3d sent = headset.sent.get(0);
    // At 90 degrees, the mount's (0.25, 0.10) points to (-0.10, 0.25).
    assertEquals(0.90, sent.getX(), 1e-9);
    assertEquals(2.25, sent.getY(), 1e-9);
    assertEquals(0.40, sent.getZ(), 1e-9);
    assertEquals(120, Math.toDegrees(sent.getRotation().getZ()), 1e-6);
  }

  // ---- pose resets ----

  @Test
  void resetNeedsAnAnswerAndThenAFrame() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(3, 0, 0));
    loop(robotAt(0, 0, 0)); // the headset hasn't moved yet
    assertUntrusted(State.NEEDS_RESET);
    assertEquals(ResetState.PENDING, quest.getResetState());

    now += 0.02;
    headset.replies.add(new QuestIO.Reply(1, true, ""));
    quest.periodic();
    assertUntrusted(State.NEEDS_RESET); // answered, but no frame yet
    loop(robotAt(3, 0, 0));
    assertEquals(State.TRUSTED, quest.getState());
    assertEquals(ResetState.SUCCEEDED, quest.getResetState());
    assertEquals(1, drain().size());
  }

  @Test
  void refusedResetFails() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(3, 0, 0));
    now += 0.02;
    frame(headsetFor(robotAt(0, 0, 0)));
    headset.replies.add(new QuestIO.Reply(1, false, "too old"));
    quest.periodic();
    assertEquals(ResetState.FAILED, quest.getResetState());
    assertEquals("too old", quest.getResetMessage());
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void unansweredResetTimesOut() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(0, 0, 0));
    for (int i = 0; i < 52; i++) {
      loop(robotAt(0, 0, 0));
    }
    assertEquals(ResetState.FAILED, quest.getResetState());
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void acceptedResetThatDoesNotMoveTheHeadsetFails() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(3, 0, 0));
    headset.replies.add(new QuestIO.Reply(1, true, ""));
    for (int i = 0; i < 52; i++) {
      loop(robotAt(0, 0, 0));
    }
    assertEquals(ResetState.FAILED, quest.getResetState());
    assertTrue(quest.getResetMessage().contains("didn't move"), quest.getResetMessage());
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void acceptedResetWithTheWrongHeadingFails() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(0, 0, 0));
    headset.replies.add(new QuestIO.Reply(1, true, ""));
    Pose3d right = headsetFor(robotAt(0, 0, 0));
    Pose3d wrong =
        new Pose3d(
            right.getTranslation(),
            right.getRotation().rotateBy(new Rotation3d(0, 0, Math.toRadians(90))));
    for (int i = 0; i < 52; i++) {
      now += 0.02;
      frame(wrong); // right place, facing the wrong way
      quest.periodic();
    }
    assertEquals(ResetState.FAILED, quest.getResetState());
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void leftoverAnswerDoesNotConfirmANewReset() {
    becomeTrusted(); // used request 1
    quest.resetPose(robotAt(0, 0, 0)); // request 2
    now += 0.02;
    headset.replies.add(new QuestIO.Reply(1, true, "")); // an old answer arrives again
    quest.periodic();
    loop(robotAt(0, 0, 0));
    assertEquals(ResetState.PENDING, quest.getResetState());
    assertUntrusted(State.NEEDS_RESET);
  }

  @Test
  void frameFromBeforeTheAnswerDoesNotConfirm() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(0.2, 0, 0)); // close enough to pass the tolerance check
    now += 0.02;
    headset.frames.add(new QuestIO.Frame(headsetFor(robotAt(0, 0, 0)), now - 0.01, true));
    headset.replies.add(new QuestIO.Reply(1, true, ""));
    quest.periodic();
    assertEquals(ResetState.PENDING, quest.getResetState());
  }

  @Test
  void losingTrackingDuringAResetFailsIt() {
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(0, 0, 0));
    headset.tracking = false;
    quest.periodic();
    assertEquals(ResetState.FAILED, quest.getResetState());
  }

  @Test
  void newResetStopsMeasurementsImmediately() {
    becomeTrusted();
    loop(robotAt(0, 0, 0));
    quest.resetPose(robotAt(1, 1, 0));
    assertTrue(drain().isEmpty());
  }

  // ---- bad data ----

  @Test
  void notANumberIsIgnored() {
    becomeTrusted();
    now += 0.02;
    frame(new Pose3d(Double.NaN, 0, 0, new Rotation3d()));
    frame(new Pose3d(0, Double.POSITIVE_INFINITY, 0, new Rotation3d()));
    quest.periodic();
    assertTrue(drain().isEmpty());
    loop(robotAt(0.01, 0, 0));
    assertEquals(1, drain().size(), "good frames still work afterward");
  }

  @Test
  void framesFromTheFutureAreIgnored() {
    becomeTrusted();
    now += 0.02;
    headset.frames.add(new QuestIO.Frame(headsetFor(robotAt(0, 0, 0)), now + 5, true));
    quest.periodic();
    assertTrue(drain().isEmpty());
    loop(robotAt(0, 0, 0));
    assertEquals(1, drain().size(), "one bad timestamp must not block later frames");
  }

  @Test
  void repeatedAndOutOfOrderFramesAreIgnored() {
    becomeTrusted();
    now += 0.02;
    Pose3d pose = headsetFor(robotAt(0, 0, 0));
    headset.frames.add(new QuestIO.Frame(pose, now, true));
    headset.frames.add(new QuestIO.Frame(pose, now, true));
    headset.frames.add(new QuestIO.Frame(pose, now - 0.01, true));
    quest.periodic();
    assertEquals(1, drain().size());
  }

  @Test
  void lateFramesAreNotPassedOnWithFreshOnes() {
    becomeTrusted();
    now += 0.4; // the robot program paused, and frames piled up
    headset.frames.add(new QuestIO.Frame(headsetFor(robotAt(0.1, 0, 0)), now - 0.3, true));
    headset.frames.add(new QuestIO.Frame(headsetFor(robotAt(0.2, 0, 0)), now - 0.01, true));
    quest.periodic();
    List<Pose2d> poses = drain();
    assertEquals(1, poses.size());
    assertEquals(0.2, poses.get(0).getX(), 1e-9);
  }

  // ---- measurements ----

  @Test
  void everyFrameIsPassedOnOnceInOrderWithTimestampsAndStdDevs() {
    becomeTrusted();
    now += 0.02;
    for (int i = 0; i < 3; i++) {
      headset.frames.add(
          new QuestIO.Frame(headsetFor(robotAt(i * 0.1, 0, 0)), now - 0.015 + i * 0.005, true));
    }
    quest.periodic();
    List<Double> times = new ArrayList<>();
    List<Double> xs = new ArrayList<>();
    quest.addMeasurements(
        (p, t, s) -> {
          xs.add(p.getX());
          times.add(t);
          assertSame(config.stdDevs(), s);
        });
    assertEquals(3, xs.size());
    for (int i = 0; i < 3; i++) {
      assertEquals(i * 0.1, xs.get(i), 1e-9);
      assertEquals(now - 0.015 + i * 0.005, times.get(i), 1e-9);
    }
    assertTrue(drain().isEmpty(), "passed on once only");
  }

  @Test
  void queueIsBoundedWhenNobodyReadsIt() {
    becomeTrusted();
    for (int i = 0; i < QuestLocalizer.MAX_QUEUED * 3; i++) {
      loop(robotAt(0, 0, 0));
    }
    assertEquals(QuestLocalizer.MAX_QUEUED, drain().size());
  }

  @Test
  void queuedMeasurementsAreDroppedWhenTrustIsLost() {
    becomeTrusted();
    loop(robotAt(0, 0, 0));
    loop(robotAt(5, 0, 0));
    assertTrue(drain().isEmpty());
  }
}
