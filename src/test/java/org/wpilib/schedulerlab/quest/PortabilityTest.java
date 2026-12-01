package org.wpilib.schedulerlab.quest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The quest package is meant to be copied into a robot project, so it may use only Java, WPILib math
 * and timing, and QuestNav: no command framework, no logging framework, nothing from SchedulerLab.
 */
class PortabilityTest {
  private static final String PACKAGE = "src/main/java/org/wpilib/schedulerlab/quest";

  /** Any qualified name, in an import or written out in the code. */
  private static final Pattern NAME =
      Pattern.compile("\\b(?:java|javax|org|gg|com|edu|swervelib|us)(?:\\.[a-z][a-z0-9_]*)+");

  private static final List<String> ALLOWED =
      List.of("java.", "org.wpilib.math.", "org.wpilib.system", "gg.questnav.questnav");

  /** Tests may run from a subfolder of the project. */
  private static Path findPackage() {
    for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
      if (Files.isDirectory(dir.resolve(PACKAGE))) {
        return dir.resolve(PACKAGE);
      }
    }
    return null;
  }

  @Test
  void usesOnlyWhatARobotProjectHas() throws IOException {
    Path folder = findPackage();
    assertNotNull(folder, "can't find " + PACKAGE);
    List<String> problems = new ArrayList<>();
    int files = 0;
    try (var paths = Files.list(folder)) {
      for (Path file : paths.filter(p -> p.toString().endsWith(".java")).toList()) {
        files++;
        for (String line : Files.readAllLines(file)) {
          if (line.startsWith("package ")) {
            continue;
          }
          Matcher m = NAME.matcher(line);
          while (m.find()) {
            String name = m.group();
            if (ALLOWED.stream().noneMatch(name::startsWith)) {
              problems.add(file.getFileName() + ": " + line.strip());
            }
          }
        }
      }
    }
    assertTrue(files >= 5, "expected the whole package, found " + files + " files");
    assertEquals(List.of(), problems);
  }
}
