---
title: How call-site rewriting works
description: What Chlorine changes in a class file, and how the sandbox keeps reflection, method handles and new class loaders inside the rules.
---

Java code calls methods with a handful of bytecode instructions: `invokestatic`, `invokevirtual`,
`invokeinterface`, `invokespecial` and `invokedynamic`. Each one names the method it calls by
its owner class, its name and its descriptor. Chlorine reads each class file before the JVM
defines it, finds the instructions that name a method a rule covers, and changes them. The JVM
then loads the changed class, and the original call is simply not there any more.

## A static call

The rule from [Getting started](/chlorine/getting-started/) redirects
`System.currentTimeMillis()` to `FixedClock.millis()`. In the class file, the call changes from
the first instruction to the second:

<div class="rewrite-pair">

```
invokestatic java/lang/System.currentTimeMillis:()J
```

```
invokestatic com/example/clock/FixedClock.millis:()J
```

</div>

The replacement takes the same arguments and returns the same type, so nothing else in the
method changes.

## Instance methods and constructors

A redirected instance method becomes a call to a static method that takes the receiver as its
first argument:

<div class="rewrite-pair">

```
invokevirtual com/example/Account.balance:()J
```

```
invokestatic com/example/Audit.balance:(Lcom/example/Account;)J
```

</div>

A redirected constructor becomes a call to a static factory. The `new` and `dup` instructions that
set up the object are removed, so the factory gets the same arguments and returns the object.

A call to a denied method is replaced with code that throws `SecurityException`.

## Calls through subclasses

A call names the class it was compiled against, which isn’t always the class that declares the
method. `ArrayList.size()` and `List.size()` are different call sites for related methods. When a
call names a subclass or subinterface of a rule’s owner, Chlorine reads the class files on the
way up to find which method the JVM would really call.

When one of those class files can’t be found, the call becomes an `invokedynamic` instead. Its
bootstrap method resolves the call the way the JVM would the first time it runs, and binds it to
the replacement if it lands on the redirected method.

## Method references and handle constants

Method references, lambdas, `ldc` of a method handle and the arguments of bootstrap methods all
name methods too, as method handle constants. Chlorine rewrites those the same way, so
`System::currentTimeMillis` refers to the replacement.

## Failing closed

When a matching call can’t be rewritten safely, Chlorine refuses the class rather than leaving the
call in place. A redirected constructor called through `super(...)` is one example: there is no
object for a factory to return. The class loader version throws `RewriteException`, and the agent
replaces the method’s body with code that throws `LinkageError`.

## What the sandbox adds

Rewriting call sites isn’t enough on its own to hold code that wants out. The code could call the
original method through reflection, look up a method handle, define a class from bytes the
rewriter never saw, or create a class loader of its own. The sandbox covers each of these with
more rules of its own, applied on top of yours:

- **Reflection and method handles.** Calls to `Method.invoke`, `Lookup.findStatic`,
  `setAccessible` and the rest go to Chlorine’s stand-ins, which receive the caller’s own lookup.
  A reflective call or a handle for a redirected method lands on the replacement, and one for a
  denied method throws.
- **Defining classes.** Every `defineClass`, `Lookup.defineClass` and hidden class goes through the
  rules before the JVM sees it.
- **Class loaders.** A class loader written in the sandbox is changed to extend one of Chlorine’s
  sealed loaders, and any parent it names outside the sandbox is replaced with the sandbox’s own
  loader. Its classes are rewritten too.
- **Visibility.** Sandboxed code sees only `java.base`, the packages you share, and the few
  Chlorine classes rewritten code calls.

The [sandbox guide](/chlorine/guides/sandbox/) has the full list, and what it doesn’t cover.

## What the agent does instead

The agent can see every class the JVM loads, so it takes a different approach. When the class that
declares a redirected method loads, the agent replaces that method’s body with a call to its
replacement. Whatever reaches the method then runs the replacement: direct calls, reflection,
method handles, lambdas and copies of the class in new class loaders. It also rewrites call sites,
so a call to an instance method reaches the replacement even when the receiver overrides it.

The JDK’s own classes are the exception: the agent leaves them alone, because a new body would
change the whole JVM. For a rule on a JDK method, it does what the sandbox does: calls to
reflection, method handle lookups and constant descriptions go to the agent’s `Gate` class, which
lands the method on its replacement, and hidden classes are rewritten before they are defined. See
[The agent](/chlorine/guides/agent/).
