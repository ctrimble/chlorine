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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.InputStream;
import java.net.URL;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import org.junit.Before;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.xiantrimble.chlorine.rewrite.fixtures.host.Box;
import com.xiantrimble.chlorine.rewrite.fixtures.host.BoxFactory;
import com.xiantrimble.chlorine.rewrite.fixtures.host.Counter;
import com.xiantrimble.chlorine.rewrite.fixtures.host.HostRedirects;
import com.xiantrimble.chlorine.rewrite.fixtures.host.Target;

public class ClassRewriterTest {
  private static final String SANDBOX = "com.xiantrimble.chlorine.rewrite.fixtures.sandbox";

  private RuleSet rules;

  @Before
  public void setUp() throws Exception {
    Target.reset();
    BoxFactory.MADE.clear();
    rules = RuleSet.builder()
        .redirect(Target.class.getMethod("success"), Target.class.getMethod("failure"))
        .redirect(Counter.class.getMethod("value"), HostRedirects.class.getMethod("boosted", Counter.class))
        .redirect(Box.class.getConstructor(String.class), BoxFactory.class.getMethod("make", String.class))
        .build();
  }

  private RewritingClassLoader sandbox() {
    URL classes = Target.class.getProtectionDomain().getCodeSource().getLocation();
    return RewritingClassLoader.builder().url(classes).isolate(SANDBOX).rules(rules).build();
  }

  @SuppressWarnings("unchecked")
  private <T> T instance(ClassLoader loader, String simpleName) throws Exception {
    return (T) loader.loadClass(SANDBOX + "." + simpleName).getDeclaredConstructor().newInstance();
  }

  @Test
  public void withoutRulesEveryRouteReachesSuccess() throws Exception {
    rules = RuleSet.EMPTY;
    RewritingClassLoader loader = sandbox();
    for (String route : new String[] {"DirectCall", "SubclassCall", "MethodReferenceCall"}) {
      this.<Runnable>instance(loader, route).run();
    }
    assertEquals(4, Target.SUCCESSES.get());
    assertEquals(0, Target.FAILURES.get());
  }

  @Test
  public void directStaticCallIsRedirected() throws Exception {
    this.<Runnable>instance(sandbox(), "DirectCall").run();
    assertEquals(0, Target.SUCCESSES.get());
    assertEquals(1, Target.FAILURES.get());
  }

  @Test
  public void callThroughSubclassIsRedirected() throws Exception {
    this.<Runnable>instance(sandbox(), "SubclassCall").run();
    assertEquals(0, Target.SUCCESSES.get());
    assertEquals(1, Target.FAILURES.get());
  }

  @Test
  public void methodReferencesAndLambdasAreRedirected() throws Exception {
    this.<Runnable>instance(sandbox(), "MethodReferenceCall").run();
    assertEquals(0, Target.SUCCESSES.get());
    assertEquals(2, Target.FAILURES.get());
  }

  @Test
  public void instanceCallIsRedirected() throws Exception {
    assertEquals(20, this.<IntSupplier>instance(sandbox(), "InstanceCall").getAsInt());
  }

  @Test
  public void constructorCallsBecomeFactoryCalls() throws Exception {
    List<Box> boxes = this.<Supplier<List<Box>>>instance(sandbox(), "ConstructorCalls").get();
    for (Box box : boxes) assertTrue(box.contents() + " skipped the factory", box.fromFactory());
    assertEquals(Arrays.asList("plain", "branch-a", "concat-7", "inner", "inner-outer", "discarded"), BoxFactory.MADE);
  }

  @Test
  public void superConstructorCallIsRejected() {
    try {
      sandbox().loadClass(SANDBOX + ".SuperCallBox");
      fail("A redirected constructor reached through super(...) must not load.");
    } catch (RewriteException expected) {
      assertTrue(expected.getMessage(), expected.getMessage().contains("super(...)"));
    } catch (ClassNotFoundException e) {
      throw new AssertionError(e);
    }
  }

  @Test
  public void unknownHierarchyIsDecidedWhenTheCallLinks() throws Exception {
    // Hide SubTarget from the rewriter, so it can't tell that SubTarget.success() is Target.success().
    String hidden = "com/xiantrimble/chlorine/rewrite/fixtures/host/SubTarget";
    ClassFileLocator test = ClassFileLocator.of(getClass().getClassLoader());
    ClassRewriter rewriter = new ClassRewriter(rules, name -> name.equals(hidden) ? null : test.locate(name));

    byte[] rewritten = rewriter.rewrite(classFile(SANDBOX + ".SubclassCall"));
    assertTrue("expected an invokedynamic call site", usesDispatch(rewritten));

    Runnable call = (Runnable) new BytesLoader(getClass().getClassLoader())
        .define(SANDBOX + ".SubclassCall", rewritten).getDeclaredConstructor().newInstance();
    call.run();
    assertEquals(0, Target.SUCCESSES.get());
    assertEquals(1, Target.FAILURES.get());
  }

  @Test
  public void classWithoutMatchesIsReturnedUnchanged() throws Exception {
    byte[] original = classFile(SANDBOX + ".NoCalls");
    assertSame(original, new ClassRewriter(rules, ClassFileLocator.of(getClass().getClassLoader())).rewrite(original));
  }

  @Test
  public void rewritingIsStable() throws Exception {
    ClassRewriter rewriter = new ClassRewriter(rules, ClassFileLocator.of(getClass().getClassLoader()));
    byte[] once = rewriter.rewrite(classFile(SANDBOX + ".ConstructorCalls"));
    byte[] twice = rewriter.rewrite(once);
    assertArrayEquals(once, twice);
  }

  @Test(expected = IllegalArgumentException.class)
  public void staticRedirectNeedsMatchingDescriptor() {
    RuleSet.builder().redirectStatic(MethodRef.of(Target.class, "success", "()V"), MethodRef.of(Target.class, "failure", "()I"));
  }

  @Test(expected = IllegalArgumentException.class)
  public void instanceRedirectNeedsReceiverArgument() {
    RuleSet.builder().redirectInstance(MethodRef.of(Counter.class, "value", "()I"), MethodRef.of(HostRedirects.class, "boosted", "()I"));
  }

  @Test(expected = IllegalArgumentException.class)
  public void constructorRedirectMustReturnOwner() {
    RuleSet.builder().redirectConstructor(MethodRef.constructor(Box.class, "(Ljava/lang/String;)V"),
        MethodRef.of(BoxFactory.class, "make", "(Ljava/lang/String;)Ljava/lang/Object;"));
  }

  private byte[] classFile(String className) throws Exception {
    try (InputStream in = getClass().getClassLoader().getResourceAsStream(className.replace('.', '/') + ".class")) {
      return in.readAllBytes();
    }
  }

  private static boolean usesDispatch(byte[] classFile) {
    boolean[] found = {false};
    new ClassReader(classFile).accept(new ClassVisitor(Opcodes.ASM9) {
      @Override
      public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        return new MethodVisitor(Opcodes.ASM9) {
          @Override
          public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle bsm, Object... args) {
            found[0] |= bsm.equals(ClassRewriter.DISPATCH);
          }
        };
      }
    }, 0);
    return found[0];
  }

  private static final class BytesLoader extends ClassLoader {
    BytesLoader(ClassLoader parent) {
      super(parent);
    }

    Class<?> define(String name, byte[] bytes) {
      return defineClass(name, bytes, 0, bytes.length);
    }
  }
}
