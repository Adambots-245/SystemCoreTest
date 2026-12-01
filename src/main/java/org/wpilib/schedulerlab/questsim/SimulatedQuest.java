package org.wpilib.schedulerlab.questsim;

import gg.questnav.questnav.PoseFrame;
import gg.questnav.questnav.protos.generated.Commands;
import gg.questnav.questnav.protos.generated.Data;
import gg.questnav.questnav.protos.wpilib.CommandProto;
import gg.questnav.questnav.protos.wpilib.CommandResponseProto;
import gg.questnav.questnav.protos.wpilib.DeviceDataProto;
import org.wpilib.framework.RobotBase;
import org.wpilib.math.geometry.Pose2d;
import org.wpilib.math.geometry.Pose3d;
import org.wpilib.math.geometry.Rotation3d;
import org.wpilib.math.geometry.Transform3d;
import org.wpilib.math.geometry.Translation3d;
import org.wpilib.math.geometry.proto.Pose3dProto;
import org.wpilib.networktables.NetworkTable;
import org.wpilib.networktables.NetworkTableInstance;
import org.wpilib.networktables.ProtobufPublisher;
import org.wpilib.networktables.ProtobufSubscriber;
import org.wpilib.networktables.PubSubOption;
import org.wpilib.networktables.StringPublisher;
import org.wpilib.system.Timer;

/**
 * Plays the part of a Quest running QuestNav, so the labs work without a headset. It connects to the
 * robot program as a separate NetworkTables client and sends the same messages the app does, at one
 * frame per robot loop (a real headset sends more). Desktop simulation only.
 *
 * <p>Like a real headset, it starts at its own origin, knows nothing about the field until it gets a
 * pose reset, and drifts.
 */
public class SimulatedQuest implements AutoCloseable {
  /** How far the reported position drifts sideways for each meter traveled. */
  public static final double DRIFT_PER_METER = 0.01;

  /** How far {@link #jump} moves the reported position, in meters. */
  public static final double JUMP_METERS = 1.0;

  private static final int DEVICE_DATA_PERIOD = 15; // about 3 times a second

  private final NetworkTableInstance m_client = NetworkTableInstance.create();
  private final NetworkTable m_table = m_client.getTable("QuestNav");
  private final ProtobufPublisher<PoseFrame> m_frames =
      m_table
          .getProtobufTopic("frameData", PoseFrame.proto)
          .publish(PubSubOption.SEND_ALL, PubSubOption.periodic(0.005));
  private final ProtobufPublisher<Data.ProtobufQuestNavDeviceData> m_device =
      m_table.getProtobufTopic("deviceData", new DeviceDataProto()).publish();
  private final ProtobufPublisher<Commands.ProtobufQuestNavCommandResponse> m_responses =
      m_table
          .getProtobufTopic("response", new CommandResponseProto())
          .publish(PubSubOption.SEND_ALL);
  private final ProtobufSubscriber<Commands.ProtobufQuestNavCommand> m_requests =
      m_table
          .getProtobufTopic("request", new CommandProto())
          .subscribe(
              Commands.ProtobufQuestNavCommand.newInstance(),
              PubSubOption.SEND_ALL,
              PubSubOption.pollStorage(20),
              PubSubOption.periodic(0.005));
  private final StringPublisher m_version = m_table.getStringTopic("version").publish();
  private final Pose3dProto m_poseProto = new Pose3dProto();

  private final String m_host;
  private final int m_port;
  private final Transform3d m_mount;

  private boolean m_running;
  private boolean m_dropout;
  private boolean m_blind;
  private boolean m_refuseResets;

  private Pose2d m_truePose = new Pose2d();
  private double m_traveled;

  // The reported pose is m_reportedBase plus however far the headset has moved since m_actualBase.
  private Pose3d m_actualBase;
  private Pose3d m_reportedBase = new Pose3d();

  private int m_frameCount;
  private int m_trackingLostCount;

  /**
   * @param host the robot program's address
   * @param port the robot program's NetworkTables port
   * @param mount where the headset really is on the robot
   * @param version the app version to report
   */
  public SimulatedQuest(String host, int port, Transform3d mount, String version) {
    m_host = host;
    m_port = port;
    m_mount = mount;
    m_actualBase = driftedHeadsetPose();
    m_version.set(version);
  }

  /**
   * Connects to the robot program.
   *
   * @return false on a real robot, where it never runs
   */
  public boolean start() {
    if (RobotBase.isReal()) {
      return false;
    }
    if (!m_running) {
      m_running = true;
      m_client.startClient("simulated-quest");
      m_client.setServer(m_host, m_port);
    }
    return true;
  }

  public void stop() {
    m_running = false;
    clearFaults();
    m_client.stopClient();
  }

  public boolean isRunning() {
    return m_running;
  }

  /** Call once per robot loop. */
  public void periodic() {
    if (!m_running) {
      return;
    }
    for (var request : m_requests.readQueueValues()) {
      answer(request);
    }
    if (!m_dropout) {
      m_frameCount++;
      double now = Timer.getMonotonicTimestamp();
      m_frames.set(new PoseFrame(reportedPose(), now, now, m_frameCount, !m_blind));
      if (m_frameCount % DEVICE_DATA_PERIOD == 1) {
        m_device.set(
            Data.ProtobufQuestNavDeviceData.newInstance()
                .setBatteryPercent(87)
                .setTrackingLostCounter(m_trackingLostCount));
      }
    }
    m_client.flush();
  }

  private void answer(Commands.ProtobufQuestNavCommand request) {
    if (request.getType() != Commands.QuestNavCommandType.POSE_RESET) {
      return;
    }
    var response =
        Commands.ProtobufQuestNavCommandResponse.newInstance()
            .setCommandId(request.getCommandId())
            .setSuccess(!m_refuseResets);
    if (m_refuseResets) {
      response.setErrorMessage("the simulated headset was told to refuse");
    } else {
      m_reportedBase = m_poseProto.unpack(request.getPoseResetPayload().getTargetPose());
      m_actualBase = driftedHeadsetPose();
    }
    m_responses.set(response);
  }

  /** Where the headset really is. */
  public Pose3d getTrueHeadsetPose() {
    return new Pose3d(m_truePose).transformBy(m_mount);
  }

  private Pose3d driftedHeadsetPose() {
    Pose3d pose = getTrueHeadsetPose();
    var drift = new Translation3d(0, DRIFT_PER_METER * m_traveled, 0);
    return new Pose3d(pose.getTranslation().plus(drift), pose.getRotation());
  }

  private Pose3d reportedPose() {
    return m_reportedBase.transformBy(new Transform3d(m_actualBase, driftedHeadsetPose()));
  }

  public Pose2d getTruePose() {
    return m_truePose;
  }

  /** Moves the simulated robot. Counts as travel, so it adds drift. */
  public void moveTo(Pose2d pose) {
    m_traveled += pose.getTranslation().getDistance(m_truePose.getTranslation());
    m_truePose = pose;
  }

  /** Picks the simulated robot up and puts it somewhere else. Reset the pose afterward. */
  public void placeAt(Pose2d pose) {
    m_truePose = pose;
  }

  /** Stops sending frames, as if the cable came out. */
  public void setDropout(boolean dropout) {
    m_dropout = dropout;
  }

  /** Loses tracking, as if the cameras were covered. */
  public void setBlind(boolean blind) {
    if (blind && !m_blind) {
      m_trackingLostCount++;
    }
    m_blind = blind;
  }

  public void setRefuseResets(boolean refuse) {
    m_refuseResets = refuse;
  }

  /** Suddenly reports a position 1 m away, as if it had recognized the wrong place. */
  public void jump() {
    m_reportedBase =
        new Pose3d(new Translation3d(JUMP_METERS, 0, 0), new Rotation3d())
            .transformBy(new Transform3d(new Pose3d(), m_reportedBase));
  }

  public void clearFaults() {
    setDropout(false);
    setBlind(false);
    setRefuseResets(false);
  }

  @Override
  public void close() {
    stop();
    m_client.close();
  }
}
