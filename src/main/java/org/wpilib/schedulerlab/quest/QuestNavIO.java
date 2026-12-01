package org.wpilib.schedulerlab.quest;

import gg.questnav.questnav.QuestNav;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import org.wpilib.math.geometry.Pose3d;

/** Talks to a Quest running the QuestNav app. Create only one: it numbers the pose resets. */
public class QuestNavIO implements QuestIO {
  private final QuestNav m_questNav = new QuestNav();
  private final List<Reply> m_replies = new ArrayList<>();

  /** QuestNav numbers its requests 1, 2, 3... and doesn't expose the number, so count along. */
  private int m_lastRequestId;

  public QuestNavIO() {
    m_questNav.onCommandSuccess(r -> m_replies.add(new Reply(r.getCommandId(), true, "")));
    m_questNav.onCommandFailure(
        r -> m_replies.add(new Reply(r.getCommandId(), false, r.getErrorMessage())));
  }

  @Override
  public void periodic() {
    m_questNav.commandPeriodic();
  }

  @Override
  public boolean isConnected() {
    return m_questNav.isConnected();
  }

  @Override
  public boolean isTracking() {
    return m_questNav.isTracking();
  }

  @Override
  public List<Frame> readFrames() {
    return Arrays.stream(m_questNav.getAllUnreadPoseFrames())
        .map(f -> new Frame(f.questPose3d(), f.dataTimestamp(), f.isTracking()))
        .toList();
  }

  @Override
  public List<Reply> readReplies() {
    List<Reply> replies = List.copyOf(m_replies);
    m_replies.clear();
    return replies;
  }

  @Override
  public int sendPose(Pose3d questPose) {
    m_questNav.setPose(questPose);
    return ++m_lastRequestId;
  }

  @Override
  public double getLatencyMs() {
    return m_questNav.getLatency();
  }

  @Override
  public OptionalInt getBatteryPercent() {
    return m_questNav.getBatteryPercent();
  }

  @Override
  public OptionalInt getTrackingLostCount() {
    return m_questNav.getTrackingLostCounter();
  }

  @Override
  public String getAppVersion() {
    return m_questNav.getQuestNavVersion();
  }

  @Override
  public String getLibraryVersion() {
    return m_questNav.getLibVersion();
  }
}
