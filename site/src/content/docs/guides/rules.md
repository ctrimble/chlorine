---
title: Rules
description: Write a RuleSet that redirects or denies method calls, changes superclasses, forbids packages or adds your own ASM visitor.
---

The class loader version’s rules are a `RuleSet`, from `com.xiantrimble.chlorine.rewrite`. Both
the [rewriting class loader](/chlorine/guides/rewriting-class-loader/) and the
[sandbox](/chlorine/guides/sandbox/) take one. Build it with `RuleSet.builder()`; a built rule set
can’t be changed, and `toBuilder()` starts a new builder with its rules.

## Naming a method

Each rule names a method with a `MethodRef`: its owner, its name and its JVM descriptor.

```java
MethodRef.of(System.class, "currentTimeMillis", "()J")
MethodRef.of("java/lang/System", "exit", "(I)V")            // internal name of the owner
MethodRef.ofInterface("java/util/List", "size", "()I")       // a method of an interface
MethodRef.constructor(StringBuilder.class, "(Ljava/lang/String;)V")
```

A descriptor lists the parameter types in parentheses and then the return type, in the JVM’s
notation: `J` is `long`, `I` is `int`, `V` is `void`, and `Ljava/lang/String;` is `String`.

## Redirecting calls

A redirect sends calls to a public static method you write. The replacement must be somewhere the
rewritten code can call it; for the sandbox, that means a [shared package](/chlorine/guides/sharing/).

```java
RuleSet rules = RuleSet.builder()
    // static: the same parameters and return type
    .redirectStatic(
        MethodRef.of(System.class, "currentTimeMillis", "()J"),
        MethodRef.of(FixedClock.class, "millis", "()J"))
    // instance: the receiver comes first
    .redirectInstance(
        MethodRef.of(Thread.class, "start", "()V"),
        MethodRef.of(Threads.class, "start", "(Ljava/lang/Thread;)V"))
    // constructor: a factory with the same parameters that returns the object
    .redirectConstructor(
        MethodRef.constructor(Random.class, "()V"),
        MethodRef.of(Seeded.class, "random", "()Ljava/util/Random;"))
    .build();
```

Each of these has a `...WithLookup` form, such as `redirectStaticWithLookup`, whose replacement
takes one more argument at the end: the calling class’s own `MethodHandles.Lookup`. A replacement
can use it to act as the caller would, or to tell callers apart.

If you already have the methods as `java.lang.reflect` objects, `redirect(Method, Method)` and
`redirect(Constructor, Method)` work out the kind of rule, and whether the replacement takes a
lookup, from the methods themselves.

## Denying calls

A denied call throws `SecurityException`:

```java
RuleSet.builder()
    .denyStatic(MethodRef.of(System.class, "exit", "(I)V"))
    .denyInstance(MethodRef.of(Thread.class, "stop", "()V"))
    .deny(Runtime.class.getMethod("halt", int.class))   // static or instance, from the method
    .build();
```

## Changing a superclass

`rebase(oldSuper, newSuper)` changes every class that extends `oldSuper` to extend `newSuper`
instead. Their `super(...)` calls go to the `newSuper` constructor with the same parameters plus a
`MethodHandles.Lookup` at the end, so `newSuper` knows which class is being built. The sandbox uses
this to turn every class loader written inside it into one of its sealed loaders.

```java
RuleSet.builder()
    .rebase("java.lang.Thread", "com.example.TrackedThread")
    .build();
```

`keepSuperCalls(member)` leaves `super.member(...)` calls alone when calls to `member` are
redirected. Use it when the replacement calls the member virtually, or an override that calls its
super version would call itself forever.

## Forbidding packages

`forbid(packagePrefix)` rejects any class that refers to a class in that package or below it.
Loading such a class fails.

```java
RuleSet.builder()
    .forbid("sun.misc")
    .build();
```

## Combining rule sets

`include(other)` adds every rule from another rule set:

```java
RuleSet all = RuleSet.builder()
    .include(clockRules)
    .include(exitRules)
    .build();
```

## Your own ASM visitor

For changes the rules can’t express, add a raw ASM `ClassVisitor`. The factory gets the name of
the class being rewritten and the next visitor in the chain, and returns your visitor:

```java
RuleSet.builder()
    .classVisitor((className, next) -> new MyVisitor(Opcodes.ASM9, next), false)
    .build();
```

Pass `true` as the second argument if your visitor changes the stack in a way that makes the
existing stack map frames wrong, and Chlorine will compute new ones.

## How calls are matched

A call matches a rule when it names the rule’s method, by owner, name and descriptor, or when it
names a subclass or subinterface that inherits that method. See
[How call-site rewriting works](/chlorine/how-it-works/) for what happens to each kind of call.
