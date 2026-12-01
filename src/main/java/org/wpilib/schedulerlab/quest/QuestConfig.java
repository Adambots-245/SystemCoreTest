package org.wpilib.schedulerlab.quest;

import org.wpilib.math.geometry.Transform3d;
import org.wpilib.math.linalg.Matrix;
import org.wpilib.math.linalg.VecBuilder;
import org.wpilib.math.numbers.N1;
import org.wpilib.math.numbers.N3;

/**
 * Settings for {@link QuestLocalizer}.
 *
 * @param robotToQuest from the robot's center to the point between the headset's lenses
 * @param stdDevs how much to trust a measurement: x (m), y (m), heading (rad)
 * @param maxFrameAgeSeconds frames older than this are ignored
 * @param maxJumpMeters a larger move between two frames means the headset lost its place
 * @param maxTurnRadians a larger turn between two frames means the headset lost its place
 * @param resetToleranceMeters after a pose reset, how close the headset must be to the new pose
 * @param resetTimeoutSeconds how long a pose reset may take before it counts as failed
 */
public record QuestConfig(
    Transform3d robotToQuest,
    Matrix<N3, N1> stdDevs,
    double maxFrameAgeSeconds,
    double maxJumpMeters,
    double maxTurnRadians,
    double resetToleranceMeters,
    double resetTimeoutSeconds) {

  /**
   * Starting values. The standard deviations are QuestNav's suggestion (2 cm, 2 cm, 5 degrees), not
   * measurements. Replace them with your own.
   *
   * @param robotToQuest from the robot's center to the point between the headset's lenses
   */
  public static QuestConfig withDefaults(Transform3d robotToQuest) {
    return new QuestConfig(
        robotToQuest,
        VecBuilder.fill(0.02, 0.02, Math.toRadians(5)),
        0.25,
        0.5,
        Math.toRadians(45),
        0.5,
        1.0);
  }
}
