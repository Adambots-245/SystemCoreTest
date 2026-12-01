package org.wpilib.schedulerlab.quest;

import org.wpilib.math.geometry.Pose2d;
import org.wpilib.math.linalg.Matrix;
import org.wpilib.math.numbers.N1;
import org.wpilib.math.numbers.N3;

/**
 * Receives robot poses measured by the Quest. It has the same shape as a WPILib pose estimator's
 * {@code addVisionMeasurement}, so a drivetrain's method reference fits:
 *
 * <pre>{@code
 * quest.addMeasurements(drive::addVisionMeasurement);
 * }</pre>
 */
@FunctionalInterface
public interface QuestMeasurementConsumer {
  /**
   * Accepts one measurement.
   *
   * @param robotPose where the robot was
   * @param timestampSeconds when it was there, in seconds on the robot's clock
   * @param stdDevs how far off the measurement might be: x (m), y (m), heading (rad)
   */
  void accept(Pose2d robotPose, double timestampSeconds, Matrix<N3, N1> stdDevs);
}
