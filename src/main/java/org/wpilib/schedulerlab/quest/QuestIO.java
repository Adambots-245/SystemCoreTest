package org.wpilib.schedulerlab.quest;

import java.util.List;
import java.util.OptionalInt;
import org.wpilib.math.geometry.Pose3d;

/**
 * The connection to the headset. {@link QuestNavIO} is the real one. Keeping it behind an interface
 * lets unit tests play the part of the headset, and keeps QuestNav's details in one file.
 */
public interface QuestIO {
  /**
   * One pose from the headset.
   *
   * @param questPose the headset's pose (not the robot's)
   * @param timestampSeconds when it was captured, on the robot's clock
   * @param tracking whether the headset knew where it was
   */
  record Frame(Pose3d questPose, double timestampSeconds, boolean tracking) {}

  /**
   * The headset's answer to a pose reset.
   *
   * @param id the number {@link #sendPose} returned
   * @param success whether the headset accepted it
   * @param message why not, if it didn't
   */
  record Reply(int id, boolean success, String message) {}

  /** Call once per robot loop, before reading anything. */
  void periodic();

  boolean isConnected();

  /** Whether the newest frame says the headset is tracking. Stays true after frames stop. */
  boolean isTracking();

  /** Every frame received since the last call, oldest first. */
  List<Frame> readFrames();

  /** Every reply received since the last call, oldest first. */
  List<Reply> readReplies();

  /**
   * Asks the headset to change its pose.
   *
   * @return a number that identifies this request in the {@link Reply}
   */
  int sendPose(Pose3d questPose);

  double getLatencyMs();

  OptionalInt getBatteryPercent();

  OptionalInt getTrackingLostCount();

  String getAppVersion();

  String getLibraryVersion();
}
