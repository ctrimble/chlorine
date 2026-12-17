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
package com.xiantrimble.chlorine.sandbox;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.xiantrimble.chlorine.rewrite.ClassFileLocator;

/**
 * Looks through the host's classes in shared packages for code that could load classes
 * outside the sandbox's rules. Shared classes are never rewritten, so a shared class loader,
 * or shared code that creates a loader or defines classes, would let sandboxed code load
 * classes the rules never see.
 *
 * <p>The check reads class files and finds direct calls. It can't see shared code that
 * reaches a loader through reflection, so shared packages should hold only code you trust
 * not to load or define classes.
 */
final class SharedPackageCheck {
  private static final Set<String> LOADER_ROOTS =
      Set.of("java/lang/ClassLoader", "java/security/SecureClassLoader", "java/net/URLClassLoader");
  private static final Set<String> LOADER_MEMBERS = Set.of("<init>", "defineClass", "newInstance");
  private static final Set<String> LOOKUP_DEFINES =
      Set.of("defineClass", "defineHiddenClass", "defineHiddenClassWithClassData");

  private final ClassLoader hostLoader;
  private final ClassFileLocator classFiles;
  private final Map<String, Boolean> loaders = new HashMap<>();

  SharedPackageCheck(ClassLoader hostLoader) {
    this.hostLoader = hostLoader;
    this.classFiles = ClassFileLocator.of(hostLoader);
  }

  /** Throws when a class in one of these packages could load classes outside the sandbox. */
  void check(List<String> sharedPrefixes) {
    Set<String> problems = new TreeSet<>();
    for (String prefix : sharedPrefixes) {
      Set<String> classes = classesUnder(prefix.replace('.', '/'));
      if (classes.isEmpty()) {
        throw new IllegalArgumentException("Can't find the host's classes in shared package "
            + prefix.substring(0, prefix.length() - 1) + " to check them. Use strictSharing(false) to share it"
            + " without the check.");
      }
      for (String internalName : classes) {
        byte[] bytes = classFiles.locate(internalName);
        if (bytes != null) problems.addAll(problemsIn(internalName, bytes));
      }
    }
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException("Shared classes aren't rewritten, so these would let sandboxed code load"
          + " classes that skip the rules: " + String.join("; ", problems)
          + ". Use strictSharing(false) to share them anyway.");
    }
  }

  private List<String> problemsIn(String internalName, byte[] bytes) {
    String className = internalName.replace('/', '.');
    List<String> problems = new ArrayList<>();
    ClassReader reader = new ClassReader(bytes);
    if (isLoader(reader.getSuperName())) {
      problems.add(className + " is a class loader");
    }
    reader.accept(new ClassVisitor(Opcodes.ASM9) {
      @Override
      public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        return new MethodVisitor(Opcodes.ASM9) {
          @Override
          public void visitMethodInsn(int opcode, String owner, String member, String desc, boolean isInterface) {
            note(owner, member);
          }

          @Override
          public void visitInvokeDynamicInsn(String member, String desc, Handle bootstrap, Object... arguments) {
            for (Object argument : arguments) visitLdcInsn(argument);
          }

          @Override
          public void visitLdcInsn(Object value) {
            if (value instanceof Handle) note(((Handle) value).getOwner(), ((Handle) value).getName());
          }

          private void note(String owner, String member) {
            if (isRisky(owner, member)) {
              problems.add(className + " calls " + owner.replace('/', '.') + "." + member);
            }
          }
        };
      }
    }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    return problems;
  }

  private boolean isRisky(String owner, String member) {
    if (owner.equals("java/lang/invoke/MethodHandles$Lookup")) return LOOKUP_DEFINES.contains(member);
    if (owner.equals("java/lang/ModuleLayer")) return member.startsWith("defineModules");
    return LOADER_MEMBERS.contains(member) && isLoader(owner);
  }

  /** True when {@code internalName} is a class loader, judged from class files alone. */
  private boolean isLoader(String internalName) {
    if (internalName == null || internalName.startsWith("[")) return false;
    if (LOADER_ROOTS.contains(internalName)) return true;
    if (internalName.equals("java/lang/Object")) return false;
    Boolean known = loaders.get(internalName);
    if (known != null) return known;
    loaders.put(internalName, false);
    byte[] bytes = classFiles.locate(internalName);
    boolean loader = bytes != null && isLoader(new ClassReader(bytes).getSuperName());
    loaders.put(internalName, loader);
    return loader;
  }

  /**
   * Internal names of the host's classes under a package path, subpackages included. Looks in
   * the directories the host loader reports for the package and, because a jar may have no
   * directory entries, in every jar and directory on the host loader's class path.
   */
  private Set<String> classesUnder(String path) {
    String directory = path.endsWith("/") ? path : path + "/";
    Set<String> names = new TreeSet<>();
    try {
      for (URL found : Collections.list(hostLoader.getResources(directory.substring(0, directory.length() - 1)))) {
        switch (found.getProtocol()) {
          case "file":
            Path base = Paths.get(found.toURI());
            addClasses(base, directory, names);
            break;
          case "jar":
            JarURLConnection connection = (JarURLConnection) found.openConnection();
            connection.setUseCaches(false);
            try (JarFile jar = connection.getJarFile()) {
              addClasses(jar, directory, names);
            }
            break;
          default:
            throw new IllegalArgumentException("Can't look through shared package " + path.replace('/', '.')
                + " at " + found + ". Use strictSharing(false) to share it without the check.");
        }
      }
      for (Path root : classPathRoots()) {
        if (Files.isDirectory(root)) {
          addClasses(root.resolve(directory), directory, names);
        } else if (Files.isRegularFile(root)) {
          try (JarFile jar = new JarFile(root.toFile())) {
            addClasses(jar, directory, names);
          }
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (URISyntaxException e) {
      throw new IllegalArgumentException(e);
    }
    return names;
  }

  private static void addClasses(Path base, String directory, Set<String> names) throws IOException {
    if (!Files.isDirectory(base)) return;
    try (Stream<Path> files = Files.walk(base)) {
      files.filter(p -> p.toString().endsWith(".class"))
          .forEach(p -> names.add(directory + base.relativize(p).toString().replace('\\', '/').replaceAll("\\.class$", "")));
    }
  }

  private static void addClasses(JarFile jar, String directory, Set<String> names) {
    for (JarEntry entry : Collections.list(jar.entries())) {
      String entryName = entry.getName();
      if (entryName.startsWith(directory) && entryName.endsWith(".class")) {
        names.add(entryName.substring(0, entryName.length() - ".class".length()));
      }
    }
  }

  /** The jars and directories the host loader reads, where it says. */
  private List<Path> classPathRoots() throws URISyntaxException {
    List<Path> roots = new ArrayList<>();
    if (hostLoader instanceof URLClassLoader) {
      for (URL url : ((URLClassLoader) hostLoader).getURLs()) {
        if ("file".equals(url.getProtocol())) roots.add(Paths.get(url.toURI()));
      }
    } else if (hostLoader == ClassLoader.getSystemClassLoader()) {
      for (String entry : System.getProperty("java.class.path", "").split(File.pathSeparator)) {
        if (!entry.isEmpty()) roots.add(Paths.get(entry));
      }
    }
    return roots;
  }
}
