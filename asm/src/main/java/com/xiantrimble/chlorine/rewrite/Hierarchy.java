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
package com.xiantrimble.chlorine.rewrite;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Class hierarchy facts read straight from class files, so nothing is loaded while a class
 * is being rewritten.
 */
final class Hierarchy {

  /** Returned by {@link #declaringClass} when the answer depends on a class that can't be found. */
  static final String UNKNOWN = "?";

  static final String OBJECT = "java/lang/Object";

  private static final ClassInfo MISSING = new ClassInfo(null, new String[0], false, Set.of());

  private static final class ClassInfo {
    final String superName;
    final String[] interfaces;
    final boolean isInterface;
    final Set<String> methods;

    ClassInfo(String superName, String[] interfaces, boolean isInterface, Set<String> methods) {
      this.superName = superName;
      this.interfaces = interfaces;
      this.isInterface = isInterface;
      this.methods = methods;
    }
  }

  private final ClassFileLocator locator;
  private final Map<String, ClassInfo> cache = new ConcurrentHashMap<>();

  Hierarchy(ClassFileLocator locator) {
    this.locator = locator;
  }

  /**
   * Resolves a method reference the way the JVM does and returns the internal name of the class
   * that declares it: the class and its superclasses first, then its superinterfaces. Returns
   * null when no class declares it, and {@link #UNKNOWN} when a class on the way can't be found.
   */
  String declaringClass(String owner, String name, String descriptor) {
    if (owner.startsWith("[")) owner = OBJECT;
    String member = name + descriptor;
    List<String> interfaces = new ArrayList<>();
    for (String type = owner; type != null; ) {
      ClassInfo info = info(type);
      if (info == MISSING) return UNKNOWN;
      if (info.methods.contains(member)) return type;
      for (String i : info.interfaces) interfaces.add(i);
      type = info.superName;
    }
    Deque<String> queue = new ArrayDeque<>(interfaces);
    Set<String> seen = new HashSet<>();
    while (!queue.isEmpty()) {
      String type = queue.removeFirst();
      if (!seen.add(type)) continue;
      ClassInfo info = info(type);
      if (info == MISSING) return UNKNOWN;
      if (info.methods.contains(member)) return type;
      for (String i : info.interfaces) queue.addLast(i);
    }
    return null;
  }

  /** The nearest common superclass, for frame computation. Falls back to Object. */
  String commonSuperClass(String a, String b) {
    if (a.equals(b)) return a;
    ClassInfo infoA = info(a);
    ClassInfo infoB = info(b);
    if (infoA == MISSING || infoB == MISSING || infoA.isInterface || infoB.isInterface) return OBJECT;
    Set<String> ancestors = new LinkedHashSet<>();
    for (String type = a; type != null; type = info(type).superName) {
      ancestors.add(type);
      if (info(type) == MISSING) return OBJECT;
    }
    for (String type = b; type != null; type = info(type).superName) {
      if (ancestors.contains(type)) return type;
      if (info(type) == MISSING) return OBJECT;
    }
    return OBJECT;
  }

  private ClassInfo info(String internalName) {
    return cache.computeIfAbsent(internalName, this::read);
  }

  private ClassInfo read(String internalName) {
    byte[] bytes = locator.locate(internalName);
    if (bytes == null) return MISSING;
    ClassReader reader = new ClassReader(bytes);
    Set<String> methods = new HashSet<>();
    reader.accept(new ClassVisitor(Opcodes.ASM9) {
      @Override
      public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        methods.add(name + descriptor);
        return null;
      }
    }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    boolean isInterface = (reader.getAccess() & Opcodes.ACC_INTERFACE) != 0;
    return new ClassInfo(reader.getSuperName(), reader.getInterfaces(), isInterface, methods);
  }
}
