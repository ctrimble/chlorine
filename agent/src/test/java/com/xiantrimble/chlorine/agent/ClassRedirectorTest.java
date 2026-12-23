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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.lang.reflect.InvocationTargetException;
import java.util.Set;

import org.example.agent.subject.Base;
import org.example.agent.subject.Caller;
import org.example.agent.subject.Replacements;
import org.example.agent.subject.Statics;
import org.example.agent.subject.Thing;
import org.junit.Test;

public class ClassRedirectorTest {
  static final String SUBJECT = "org.example.agent.subject.";

  static final AgentRules RULES = AgentRules.builder()
      .redirectInstance(Member.of(Base.class, "name", "()Ljava/lang/String;"),
          Member.of(Replacements.class, "name", "(Lorg/example/agent/subject/Base;)Ljava/lang/String;"))
      .redirectConstructor(Member.of(Thing.class, Member.CONSTRUCTOR, "(Ljava/lang/String;)V"),
          Member.of(Replacements.class, "thing", "(Ljava/lang/String;)Lorg/example/agent/subject/Thing;"))
      .redirectStatic(Member.of(Statics.class, "original", "()Ljava/lang/String;"),
          Member.of(Replacements.class, "original", "()Ljava/lang/String;"))
      .build();

  @Test
  public void instanceCallsGoToTheReplacementEvenWhenOverridden() throws Throwable {
    assertEquals("replaced Sub", call(loader(Set.of("Caller")), "virtualCall"));
  }

  @Test
  public void aRedirectedMethodsOwnBodyCallsTheReplacement() throws Throwable {
    Class<?> base = loader(Set.of("Base")).loadClass(SUBJECT + "Base");
    Object instance = base.getConstructor().newInstance();
    assertEquals("replaced Base", base.getMethod("name").invoke(instance));
  }

  @Test
  public void newCallsTheFactory() throws Throwable {
    ClassLoader loader = loader(Set.of("Caller"));
    assertEquals("made a", call(loader, "constructor", true));
    assertEquals("made b", call(loader, "constructor", false));
    assertEquals("made made inner", call(loader, "nestedConstructor"));
  }

  @Test
  public void methodHandleConstantsAreRedirected() throws Throwable {
    ClassLoader loader = loader(Set.of("Caller"));
    assertEquals("replaced", call(loader, "methodReference"));
    assertEquals("made ref", call(loader, "constructorReference"));
  }

  @Test
  public void classesNoRuleMentionsAreLeftAlone() {
    assertNull(new ClassRedirector(RULES).rewrite(getClass().getClassLoader(), classFile(SUBJECT + "Sub")));
    assertNull(new ClassRedirector(RULES, false).rewrite(getClass().getClassLoader(), classFile(ClassRedirectorTest.class.getName())));
  }

  @Test
  public void reflectionIsSentToTheGate() {
    // This test class calls Method.invoke and setAccessible, so the gates rewrite it.
    byte[] rewritten = new ClassRedirector(RULES).rewrite(getClass().getClassLoader(), classFile(ClassRedirectorTest.class.getName()));
    String text = new String(rewritten, java.nio.charset.StandardCharsets.ISO_8859_1);
    assertTrue(text.contains(Gates.GATE));
  }

  @Test
  public void codeThatCantBeRewrittenSafelyThrowsInstead() throws Throwable {
    // new Thing, dup, astore 0, ldc, invokespecial: the copy in the local escapes the usual shape.
    ClassDesc thing = ClassDesc.of(SUBJECT + "Thing");
    byte[] odd = ClassFile.of().build(ClassDesc.of(SUBJECT + "Odd"), cls -> cls
        .withFlags(AccessFlag.PUBLIC)
        .withMethodBody("make", MethodTypeDesc.of(ConstantDescs.CD_Object),
            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> code
                .new_(thing).dup().astore(0).ldc("odd")
                .invokespecial(thing, ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String))
                .aload(0).areturn()));
    byte[] rewritten = new ClassRedirector(RULES).rewrite(getClass().getClassLoader(), odd);
    Class<?> type = new ChildFirst(Set.of()) {
      {
        defineClass(SUBJECT + "Odd", rewritten, 0, rewritten.length);
      }
    }.loadClass(SUBJECT + "Odd");
    try {
      type.getMethod("make").invoke(null);
      fail("the original code ran");
    } catch (InvocationTargetException e) {
      assertTrue(String.valueOf(e.getCause()), e.getCause() instanceof LinkageError);
    }
  }

  @Test
  public void aHandleToAnotherClasssResolveMethodThrowsInstead() throws Throwable {
    // A subclass of DynamicConstantDesc could inherit the JDK's resolve method, and a handle can't
    // go through the gate the way a call does.
    MethodHandleDesc handle = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.VIRTUAL,
        ClassDesc.of(SUBJECT + "SomeConstant"), "resolveConstantDesc",
        MethodTypeDesc.of(ConstantDescs.CD_Object, ClassDesc.of("java.lang.invoke.MethodHandles$Lookup")));
    byte[] odd = ClassFile.of().build(ClassDesc.of(SUBJECT + "HandleHolder"), cls -> cls
        .withFlags(AccessFlag.PUBLIC)
        .withMethodBody("make", MethodTypeDesc.of(ConstantDescs.CD_Object),
            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, code -> code.ldc(handle).areturn()));
    byte[] rewritten = new ClassRedirector(RULES).rewrite(getClass().getClassLoader(), odd);
    Class<?> type = new ChildFirst(Set.of()) {
      {
        defineClass(SUBJECT + "HandleHolder", rewritten, 0, rewritten.length);
      }
    }.loadClass(SUBJECT + "HandleHolder");
    try {
      type.getMethod("make").invoke(null);
      fail("the handle was made");
    } catch (InvocationTargetException e) {
      assertTrue(String.valueOf(e.getCause()), e.getCause() instanceof LinkageError);
    }
  }

  @Test
  public void rulesCantRedirectWhatTheGateHandles() {
    AgentRules rules = AgentRules.builder()
        .redirectInstance(Member.of("java.lang.reflect.Method", "invoke", "(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;"),
            Member.of(Replacements.class, "invoke", "(Ljava/lang/reflect/Method;Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;"))
        .build();
    try {
      AgentInstaller.check(rules);
      fail("accepted a rule on Method.invoke");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage(), expected.getMessage().contains("java.lang.reflect.Method.invoke"));
    }
  }

  @Test
  public void replacementsMustHaveTheRightDescriptor() {
    try {
      AgentRules.builder().redirectInstance(Member.of(Base.class, "name", "()Ljava/lang/String;"),
          Member.of(Replacements.class, "original", "()Ljava/lang/String;"));
      fail("accepted a replacement without the receiver");
    } catch (IllegalArgumentException expected) {
      assertTrue(expected.getMessage(), expected.getMessage().contains("(Lorg/example/agent/subject/Base;)Ljava/lang/String;"));
    }
  }

  @Test
  public void rulesCantBeChangedThroughReflection() throws Exception {
    var field = AgentRules.class.getDeclaredField("redirects");
    field.setAccessible(true);
    try {
      field.set(RULES, java.util.Map.of());
      fail("changed a record's component");
    } catch (IllegalAccessException expected) {
      // records' fields are final for reflection too
    }
  }

  private static Object call(ClassLoader loader, String method, Object... args) throws Throwable {
    Class<?> caller = loader.loadClass(Caller.class.getName());
    Class<?>[] types = new Class<?>[args.length];
    for (int i = 0; i < args.length; i++) types[i] = args[i] instanceof Boolean ? boolean.class : args[i].getClass();
    try {
      return caller.getMethod(method, types).invoke(null, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }

  /** Loads the subject classes itself, rewriting the ones named in {@code rewritten}. */
  private static ClassLoader loader(Set<String> rewritten) {
    return new ChildFirst(rewritten);
  }

  static byte[] classFile(String name) {
    try (InputStream in = ClassRedirectorTest.class.getClassLoader().getResourceAsStream(name.replace('.', '/') + ".class")) {
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static class ChildFirst extends ClassLoader {
    private final Set<String> rewritten;

    ChildFirst(Set<String> rewritten) {
      super(ClassRedirectorTest.class.getClassLoader());
      this.rewritten = rewritten;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
      if (!name.startsWith(SUBJECT)) return super.loadClass(name, resolve);
      synchronized (getClassLoadingLock(name)) {
        Class<?> loaded = findLoadedClass(name);
        if (loaded != null) return loaded;
        byte[] bytes = classFile(name);
        if (rewritten.contains(name.substring(SUBJECT.length()))) {
          byte[] changed = new ClassRedirector(RULES).rewrite(this, bytes);
          if (changed != null) bytes = changed;
        }
        return defineClass(name, bytes, 0, bytes.length);
      }
    }
  }
}
