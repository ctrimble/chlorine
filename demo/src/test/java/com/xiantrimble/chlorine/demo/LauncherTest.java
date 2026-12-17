/**
 *   Copyright 2026 Christian Trimble
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an "AS IS" BASIS,
 *    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *    See the License for the specific language governing permissions and
 *    limitations under the License.
 */
package com.xiantrimble.chlorine.demo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

/** Every example in demo/examples reaches success() without the sandbox and loses inside it. */
@RunWith(Parameterized.class)
public class LauncherTest {
  static final Path EXAMPLES = Paths.get("examples");

  @Parameters(name = "{0}")
  public static List<Object[]> examples() throws IOException {
    List<Object[]> examples = new ArrayList<>();
    try (Stream<Path> files = Files.list(EXAMPLES)) {
      for (Path file : files.filter(p -> p.toString().endsWith(".java")).sorted().collect(Collectors.toList())) {
        examples.add(new Object[] {file.getFileName().toString()});
      }
    }
    return examples;
  }

  private final String example;

  public LauncherTest(String example) {
    this.example = example;
  }

  @Test
  public void winsWithoutTheSandbox() {
    String output = run(false, Launcher.WIN);
    assertTrue(output, output.contains("WIN: success() ran."));
  }

  @Test
  public void losesInTheSandbox() {
    String output = run(true, Launcher.LOSE);
    assertTrue(output, output.contains("LOSE: success() never ran."));
  }

  private String run(boolean sealed, int expected) {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    int code = Launcher.run(new String[] {EXAMPLES.resolve(example).toString()}, out, sealed);
    String output = bytes.toString(StandardCharsets.UTF_8);
    assertEquals(output, expected, code);
    return output;
  }
}
