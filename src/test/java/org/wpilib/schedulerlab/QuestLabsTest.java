package org.wpilib.schedulerlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.wpilib.command3.Scheduler;
import org.wpilib.hardware.hal.HAL;
import org.wpilib.math.geometry.Pose2d;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Rotation2d;
import org.wpilib.networktables.NetworkTable;
import org.wpilib.networktables.NetworkTableInstance;
import org.wpilib.schedulerlab.mechanisms.Elevator;
import org.wpilib.schedulerlab.mechanisms.Intake;
import org.wpilib.schedulerlab.mechanisms.Wrist;
import org.wpilib.schedulerlab.quest.QuestLocalizer;
import org.wpilib.schedulerlab.quest.QuestLocalizer.ResetState;
import org.wpilib.schedulerlab.quest.QuestLocalizer.State;
import org.wpilib.schedulerlab.questsim.SimulatedQuest;

/**
 * Runs labs 9 to 16 from start to finish, in real time, with the simulated headset talking to the
 * real QuestNav library over a real NetworkTables connection. The robot stays disabled throughout.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class QuestLabsTest {
  private static final int PORT = 25811; // not the port a running simulation uses

  private static QuestLabs labs;
  private static QuestLocalizer quest;
  private static SimulatedQuest sim;
  private static NetworkTable table;

  @BeforeAll
  static void setup() {
    assertTrue(HAL.initialize());
    NetworkTableInstance robot = NetworkTableInstance.getDefault();
    robot.startServer("", "127.0.0.1", "", PORT);
    table = robot.getTable("SchedulerLab");
    labs = new QuestLabs(new Labs(new Elevator(), new Wrist(), new Intake()), PORT);
    quest = labs.getLocalizer();
    sim = labs.getSimulatedQuest();
  }

  @AfterAll
  static void teardown() {
    sim.close();
    NetworkTableInstance.getDefault().stopServer();
  }

  private static void loop() {
    labs.periodic();
    Scheduler.getDefault().run();
    NetworkTableInstance.getDefault().flushLocal();
    try {
      Thread.sleep(20);
    } catch (InterruptedException e) {
      throw new AssertionError(e);
    }
  }

  private static boolean loopUntil(BooleanSupplier done, double seconds) {
    for (int i = 0; i < seconds * 50 && !done.getAsBoolean(); i++) {
      loop();
    }
    return done.getAsBoolean();
  }

  private static void set(String flag, boolean value) {
    table.getEntry(flag).setBoolean(value);
  }

  private static boolean get(String flag) {
    return table.getEntry(flag).getBoolean(false);
  }

  private static void startLab(int lab) {
    loop();
    set("lab" + lab, true);
    loop();
  }

  /** Runs a lab to the end and returns its one-line result. */
  private static String run(int lab) {
    startLab(lab);
    assertTrue(loopUntil(() -> !get("lab" + lab), 40), "lab " + lab + " didn't finish");
    QuestLabs.Result result = labs.getResult(lab).orElseThrow();
    assertTrue(result.ok(), "lab " + lab + ": " + result.summary());
    return result.summary();
  }

  private static double[] numbers(String text) {
    Matcher m = Pattern.compile("-?\\d+(\\.\\d+)?").matcher(text);
    return m.results().mapToDouble(r -> Double.parseDouble(r.group())).toArray();
  }

  @Test
  @Order(1)
  void everyLabStopsPolitelyWithNoHeadset() {
    for (int lab = 9; lab <= 16; lab++) {
      startLab(lab);
    }
    assertTrue(
        loopUntil(
            () -> {
              for (int lab = 9; lab <= 16; lab++) {
                if (get("lab" + lab)) {
                  return false;
                }
              }
              return true;
            },
            15));
    for (int lab = 9; lab <= 16; lab++) {
      assertFalse(labs.getResult(lab).orElseThrow().ok());
      assertTrue(labs.getResult(lab).orElseThrow().summary().contains("questSim"));
    }
    assertEquals(State.DISCONNECTED, quest.getState());
  }

  @Test
  @Order(2)
  void simulatedHeadsetConnectsAndNeedsAReset() {
    set("questSim", true);
    assertTrue(loopUntil(() -> quest.getState() == State.NEEDS_RESET, 10), "" + quest.getState());
    assertEquals(
        quest.getIO().getLibraryVersion(), quest.getIO().getAppVersion(), "no version warnings");
    assertTrue(loopUntil(() -> quest.getIO().getBatteryPercent().isPresent(), 2));
    assertEquals(87, quest.getIO().getBatteryPercent().getAsInt());
  }

  @Test
  @Order(3)
  void lab9MeasuresTheFrameRate() {
    double rate = numbers(run(9))[0];
    assertTrue(rate > 25 && rate < 60, "frames per second: " + rate);
  }

  @Test
  @Order(4)
  void lab10FindsTheAxes() {
    double[] n = numbers(run(10));
    assertEquals(1.0, n[0], 0.02, "forward is +X");
    assertEquals(1.0, n[1], 0.03, "left is +Y");
    assertEquals(90, n[2], 0.5, "counterclockwise is positive");
  }

  @Test
  @Order(5)
  void lab11TakesAwayTheMountingOffset() {
    double[] n = numbers(run(11));
    assertEquals(2 * Math.hypot(0.25, 0.10), n[0], 0.01, "the headset is farthest at 180 degrees");
    assertEquals(0, n[1], 0.01, "the robot's center stays put");
  }

  @Test
  @Order(6)
  void lab12ResetsThePose() {
    double[] n = numbers(run(12));
    assertTrue(n[0] < 500, "reset took " + n[0] + " ms");
    assertEquals(0, n[1], 0.01);
  }

  @Test
  @Order(7)
  void lab13CatchesEveryFault() {
    assertTrue(run(13).contains("all three"));
  }

  @Test
  @Order(8)
  void lab14MeasuresTheDrift() {
    double[] n = numbers(run(14)); // "after about 4 m: E cm and A deg"
    assertEquals(4.0, n[1], 0.2, "1 cm per meter around a 4 m loop");
    assertEquals(0, n[2], 0.1);
  }

  @Test
  @Order(9)
  void lab15MeasuresTheDistanceToATag() {
    assertTrue(numbers(run(15))[0] <= 1.0, "only drift should be left");
  }

  @Test
  @Order(10)
  void lab16QuestBeatsSlippingWheels() {
    double[] n = numbers(run(16));
    assertEquals(36, n[0], 1.5, "10% of 3 m and of 2 m");
    assertTrue(n[1] < 12, "with the Quest: " + n[1] + " cm");
  }

  @Test
  @Order(11)
  void refusedResetIsReportedAndNotTrusted() {
    sim.placeAt(new Pose2d());
    sim.setRefuseResets(true);
    assertTrue(quest.resetPose(new Pose3d()));
    assertTrue(loopUntil(() -> quest.getResetState() == ResetState.FAILED, 2));
    assertTrue(quest.getResetMessage().contains("refuse"), quest.getResetMessage());
    assertEquals(State.NEEDS_RESET, quest.getState());
    sim.setRefuseResets(false);
  }

  @Test
  @Order(12)
  void faultDuringALabStopsIt() {
    startLab(14);
    assertTrue(loopUntil(() -> quest.getState() == State.TRUSTED, 5));
    for (int i = 0; i < 10; i++) {
      loop();
    }
    set("questSimJump", true);
    assertTrue(loopUntil(() -> !get("lab14"), 20));
    QuestLabs.Result result = labs.getResult(14).orElseThrow();
    assertFalse(result.ok());
    assertTrue(result.summary().contains("jumped"), result.summary());
    assertFalse(get("questSimJump"), "the flag switches itself back");
  }

  @Test
  @Order(13)
  void faultFlagsWorkOutsideALab() {
    sim.placeAt(new Pose2d(0, 0, new Rotation2d()));
    for (int i = 0; i < 10; i++) {
      loop();
    }
    quest.resetPose(new Pose3d());
    assertTrue(loopUntil(() -> quest.getState() == State.TRUSTED, 3));
    set("questSimBlind", true);
    assertTrue(loopUntil(() -> quest.getState() == State.NOT_TRACKING, 2));
    set("questSimBlind", false);
    assertTrue(loopUntil(() -> quest.getState() == State.NEEDS_RESET, 2));
    set("questSimDropout", true);
    assertTrue(loopUntil(() -> quest.getState() == State.DISCONNECTED, 2));
    set("questSimDropout", false);
    assertTrue(loopUntil(() -> quest.getState() == State.NEEDS_RESET, 2));
  }

  @Test
  @Order(14)
  void cancelingALabClearsItsFaults() {
    startLab(13);
    assertTrue(loopUntil(() -> quest.getState() == State.DISCONNECTED, 10), "first fault");
    Scheduler.getDefault().cancelAll();
    assertTrue(
        loopUntil(() -> quest.getState() == State.NEEDS_RESET, 3), "frames should come back");
    loop();
    assertFalse(get("lab13"));
  }

  @Test
  @Order(15)
  void simulatedHeadsetWontStartOverARealOne() {
    set("questSim", false);
    assertTrue(loopUntil(() -> quest.getState() == State.DISCONNECTED, 5));
    // A second simulated headset plays the real one.
    try (SimulatedQuest real =
        new SimulatedQuest("127.0.0.1", PORT, QuestLabs.ROBOT_TO_QUEST, "app")) {
      assertTrue(real.start());
      quest.getIO();
      for (int i = 0; i < 250 && !quest.getIO().isConnected(); i++) {
        real.periodic();
        loop();
      }
      assertTrue(quest.getIO().isConnected());
      set("questSim", true);
      for (int i = 0; i < 5; i++) {
        real.periodic();
        loop();
      }
      assertFalse(sim.isRunning());
      assertFalse(get("questSim"));
    }
  }
}
