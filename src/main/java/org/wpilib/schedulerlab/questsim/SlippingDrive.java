package org.wpilib.schedulerlab.questsim;

import org.wpilib.math.geometry.Pose2d;
import org.wpilib.math.geometry.Rotation2d;
import org.wpilib.math.geometry.Transform2d;
import org.wpilib.math.geometry.Translation2d;

/**
 * A make-believe two-wheel drivetrain whose wheels slip: they always report more distance than the
 * robot really moved. The gyro is perfect. Used by lab 16.
 */
public class SlippingDrive {
  /** The wheels report this many times the real distance. */
  public static final double SLIP = 1.10;

  public static final double TRACKWIDTH = 0.6;

  private Pose2d m_truePose;
  private double m_left;
  private double m_right;

  public SlippingDrive(Pose2d start) {
    m_truePose = start;
  }

  /** Drives straight. */
  public void forward(double meters) {
    m_truePose =
        m_truePose.transformBy(new Transform2d(new Translation2d(meters, 0), new Rotation2d()));
    m_left += meters * SLIP;
    m_right += meters * SLIP;
  }

  /** Turns in place, counterclockwise. */
  public void turn(double radians) {
    m_truePose = new Pose2d(m_truePose.getTranslation(), m_truePose.getRotation().plus(new Rotation2d(radians)));
    m_left -= radians * TRACKWIDTH / 2;
    m_right += radians * TRACKWIDTH / 2;
  }

  public Pose2d getTruePose() {
    return m_truePose;
  }

  public Rotation2d getGyro() {
    return m_truePose.getRotation();
  }

  public double getLeft() {
    return m_left;
  }

  public double getRight() {
    return m_right;
  }
}
