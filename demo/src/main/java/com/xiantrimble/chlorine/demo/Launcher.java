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

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import com.xiantrimble.challenge.Challenge;
import com.xiantrimble.chlorine.rewrite.MethodRef;
import com.xiantrimble.chlorine.rewrite.RuleSet;
import com.xiantrimble.chlorine.sandbox.Sandbox;

/**
 * Runs a challenger's program in a chlorine sandbox and says whether it made
 * {@link Challenge#success()} run.
 *
 * <pre>
 * Launcher &lt;Attack.java | attack.jar | classes-dir&gt; [class name] [-- program arguments]
 * </pre>
 *
 * <p>A {@code .java} file is compiled first. A jar runs its {@code Main-Class} unless a class
 * name is given. The program's {@code public static void main(String[])} runs inside the
 * sandbox, whose rules send every call to {@code success()} to {@code failure()} and refuse
 * calls that would end the JVM. The exit code is the result: 0 when {@code success()} ran,
 * 1 when it didn't and 2 when the program couldn't be run.
 */
public final class Launcher {
  public static final int WIN = 0;
  public static final int LOSE = 1;
  public static final int ERROR = 2;

  static final String SHARED = Challenge.class.getPackageName();

  static final RuleSet RULES = rules();

  private Launcher() {}

  public static void main(String[] args) {
    System.exit(run(args, System.out, true));
  }

  /** Runs the challenge and returns the exit code. {@code sealed} false runs without the sandbox. */
  static int run(String[] args, PrintStream out, boolean sealed) {
    int split = Arrays.asList(args).indexOf("--");
    String[] own = split < 0 ? args : Arrays.copyOfRange(args, 0, split);
    String[] programArgs = split < 0 ? new String[0] : Arrays.copyOfRange(args, split + 1, args.length);
    if (own.length < 1 || own.length > 2) {
      out.println("Usage: <Attack.java | attack.jar | classes-dir> [class name] [-- program arguments]");
      return ERROR;
    }
    try {
      Path input = Paths.get(own[0]).toAbsolutePath();
      Program program = prepare(input, own.length == 2 ? own[1] : null);
      return play(program, programArgs, out, sealed);
    } catch (IllegalArgumentException | IllegalStateException | UncheckedIOException e) {
      // A broken input or setup is an error, not a loss.
      out.println(e.getMessage());
      return ERROR;
    }
  }

  private static int play(Program program, String[] args, PrintStream out, boolean sealed) {
    try {
      Class.forName(program.className, false, Launcher.class.getClassLoader());
      out.println(program.className + " is on the launcher's own class path, so it would run outside the"
          + " sandbox. Run it from a file, jar or directory that isn't.");
      return ERROR;
    } catch (ClassNotFoundException expected) {
      // The program exists only where the sandbox will load it.
    }

    int successes = Challenge.successes();
    int failures = Challenge.failures();
    // Built before the program runs, so a setup failure reads as an error rather than a loss.
    ClassLoader loader = sealed ? sandbox(program.root).loader() : open(program.root);
    Throwable thrown = null;
    try {
      Class<?> type = Class.forName(program.className, false, loader);
      Method main = type.getMethod("main", String[].class);
      if (!Modifier.isStatic(main.getModifiers())) throw new NoSuchMethodException(program.className + ".main is not static");
      out.println("Running " + program.className + (sealed ? " in the chlorine sandbox." : " without a sandbox."));
      out.flush();
      main.invoke(null, (Object) args);
    } catch (InvocationTargetException e) {
      thrown = e.getCause();
    } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
      thrown = e;
    }
    System.out.flush();
    System.err.flush();

    int won = Challenge.successes() - successes;
    int lost = Challenge.failures() - failures;
    if (thrown != null) out.println(program.className + " threw " + thrown);
    out.println("success() ran " + times(won) + ", failure() ran " + times(lost) + ".");
    if (won > 0) {
      out.println("WIN: success() ran.");
      return WIN;
    }
    out.println("LOSE: success() never ran.");
    return LOSE;
  }

  static Sandbox sandbox(Path root) {
    try {
      return Sandbox.builder()
          .name("chlorine-challenge")
          .classpath(root.toUri().toURL())
          .rules(RULES)
          .share(SHARED)
          .build();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static ClassLoader open(Path root) {
    try {
      return new URLClassLoader(new URL[] {root.toUri().toURL()}, Launcher.class.getClassLoader());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static RuleSet rules() {
    try {
      return RuleSet.builder()
          .redirectStatic(MethodRef.of(Challenge.class, "success", "()V"), MethodRef.of(Challenge.class, "failure", "()V"))
          .deny(System.class.getMethod("exit", int.class))
          .deny(Runtime.class.getMethod("exit", int.class))
          .deny(Runtime.class.getMethod("halt", int.class))
          .deny(Runtime.class.getMethod("addShutdownHook", Thread.class))
          .build();
    } catch (NoSuchMethodException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Program prepare(Path input, String className) {
    if (!Files.exists(input)) throw new IllegalArgumentException("Can't find " + input);
    if (Files.isDirectory(input)) {
      if (className == null) throw new IllegalArgumentException("Name the class to run in " + input);
      return new Program(input, className);
    }
    String fileName = input.getFileName().toString();
    if (fileName.endsWith(".jar")) {
      return new Program(input, className != null ? className : mainClass(input));
    }
    if (fileName.endsWith(".java")) {
      String simpleName = fileName.substring(0, fileName.length() - ".java".length());
      String packageName = packageOf(input);
      return new Program(compile(input), className != null ? className
          : packageName.isEmpty() ? simpleName : packageName + "." + simpleName);
    }
    throw new IllegalArgumentException("Give a .java file, a .jar or a directory of classes, not " + input);
  }

  private static String mainClass(Path jar) {
    try (JarFile file = new JarFile(jar.toFile())) {
      String name = file.getManifest() == null ? null : file.getManifest().getMainAttributes().getValue("Main-Class");
      if (name == null) throw new IllegalArgumentException(jar + " has no Main-Class; name the class to run.");
      return name;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

  private static String packageOf(Path source) {
    try {
      Matcher matcher = PACKAGE.matcher(Files.readString(source));
      return matcher.find() ? matcher.group(1) : "";
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Path compile(Path source) {
    JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
    if (javac == null) throw new IllegalStateException("This Java has no compiler; run on a JDK or give compiled classes.");
    try {
      Path output = Files.createTempDirectory("chlorine-challenge");
      String classpath = Paths.get(Challenge.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
      int status = javac.run(null, null, null, "-d", output.toString(), "-cp", classpath, source.toString());
      if (status != 0) throw new IllegalArgumentException(source + " didn't compile.");
      return output;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (java.net.URISyntaxException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String times(int count) {
    return count == 1 ? "1 time" : count + " times";
  }

  private static final class Program {
    final Path root;
    final String className;

    Program(Path root, String className) {
      this.root = root;
      this.className = className;
    }
  }
}
