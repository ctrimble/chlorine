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
package com.xiantrimble.chlorine.agent;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.instrument.Instrumentation;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

/**
 * A Java agent that applies call rules to every class the JVM loads. Start it with
 *
 * <pre>
 * java -javaagent:chlorine-agent.jar=com.example.MyRules -jar app.jar
 * </pre>
 *
 * where {@code com.example.MyRules} is a public class on the class path with a public no-argument
 * constructor that implements {@code Supplier<AgentRules>}. A program that has an
 * {@link Instrumentation} can call {@link AgentInstaller#install(Instrumentation, AgentRules)}
 * instead.
 *
 * <p>Started with {@code -javaagent} or attached, the agent first adds its own jar to the boot
 * class path, so every class loader can reach {@link Gate}, which rewritten code calls. This class
 * names no other part of the agent in its methods' signatures and touches none until then, so the
 * rest loads from the boot class path.
 *
 * <p>The agent keeps nothing that the running program could change: the rules are immutable, the
 * {@link Instrumentation} is never stored, and reflection on the agent's own classes is refused.
 */
public final class ChlorineAgent {
  private ChlorineAgent() {}

  public static void premain(String args, Instrumentation instrumentation) {
    moveToBootClassPath(instrumentation);
    AgentInstaller.start(args, instrumentation);
  }

  public static void agentmain(String args, Instrumentation instrumentation) {
    moveToBootClassPath(instrumentation);
    AgentInstaller.start(args, instrumentation);
  }

  /** Adds the jar this class came from to the boot class path, or a copy when it came from a directory. */
  private static void moveToBootClassPath(Instrumentation instrumentation) {
    CodeSource source = ChlorineAgent.class.getProtectionDomain().getCodeSource();
    if (source == null) return;
    try {
      Path path = Path.of(source.getLocation().toURI());
      instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(Files.isDirectory(path)
          ? jarOf(path).toFile() : path.toFile()));
    } catch (IOException e) {
      throw new UncheckedIOException("chlorine-agent could not add itself to the boot class path", e);
    } catch (URISyntaxException e) {
      throw new IllegalStateException("chlorine-agent could not find its own jar", e);
    }
  }

  private static Path jarOf(Path classes) throws IOException {
    Path jar = Files.createTempFile("chlorine-agent", ".jar");
    jar.toFile().deleteOnExit();
    try (OutputStream file = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(file);
        Stream<Path> walk = Files.walk(classes)) {
      List<Path> files = walk.filter(Files::isRegularFile).toList();
      for (Path path : files) {
        out.putNextEntry(new JarEntry(classes.relativize(path).toString().replace(path.getFileSystem().getSeparator(), "/")));
        out.write(Files.readAllBytes(path));
        out.closeEntry();
      }
    }
    return jar;
  }
}
