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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.Test;

/** The JBang script compiles chlorine from source, so its list must match the modules. */
public class ScriptTest {
  private static final Path SCRIPT = Paths.get("jbang/ChlorineChallenge.java");

  @Test
  public void scriptListsEveryMainSource() throws IOException {
    Set<String> listed = new TreeSet<>();
    Matcher sources = Pattern.compile("^//SOURCES \\.\\./\\.\\./(\\S+)$", Pattern.MULTILINE).matcher(Files.readString(SCRIPT));
    while (sources.find()) listed.add(sources.group(1));
    Set<String> actual = new TreeSet<>();
    Path root = Paths.get("..");
    for (String module : new String[] {"core", "asm", "demo"}) {
      try (Stream<Path> files = Files.walk(root.resolve(module).resolve("src/main/java"))) {
        // package-info.java only documents a package, so the script doesn't need it.
        files.filter(p -> p.toString().endsWith(".java") && !p.endsWith("package-info.java"))
            .forEach(p -> actual.add(root.relativize(p).toString().replace('\\', '/')));
      }
    }
    assertEquals(actual, listed);
  }

  @Test
  public void scriptUsesTheBuildsAsmVersion() throws IOException {
    Matcher version = Pattern.compile("<asm.version>(.+)</asm.version>").matcher(Files.readString(Paths.get("../pom.xml")));
    assertTrue(version.find());
    String script = Files.readString(SCRIPT);
    Matcher artifacts = Pattern.compile("<groupId>org.ow2.asm</groupId>\\s*<artifactId>([^<]+)</artifactId>")
        .matcher(Files.readString(Paths.get("../asm/pom.xml")));
    int count = 0;
    while (artifacts.find()) {
      String dep = "//DEPS org.ow2.asm:" + artifacts.group(1) + ":" + version.group(1) + "\n";
      assertTrue("script is missing " + dep.trim(), script.contains(dep));
      count++;
    }
    assertEquals(4, count);
  }
}
