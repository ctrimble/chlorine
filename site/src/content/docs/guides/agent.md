---
title: The agent
description: chlorine-agent applies redirect rules to every class the JVM loads, from any class loader, using the JDK’s class-file API.
---

`chlorine-agent` is a `java.lang.instrument` agent. Its rules apply to every class the JVM loads
outside the JDK itself, from any class loader. It uses only the JDK’s class-file API,
`java.lang.classfile`, and depends on nothing else.

## Writing the rules

The agent’s rules are an `AgentRules`, which redirect static methods, instance methods and
constructors to public static methods, as a [`RuleSet`](/chlorine/guides/rules/) does. Methods are
named with `Member`, which works like `MethodRef`.

Put them in a public class with a public no-argument constructor that implements
`Supplier<AgentRules>`:

```java
import java.util.function.Supplier;

import com.xiantrimble.chlorine.agent.AgentRules;
import com.xiantrimble.chlorine.agent.Member;

public class ClockRules implements Supplier<AgentRules> {
  @Override
  public AgentRules get() {
    return AgentRules.builder()
        .redirectStatic(
            Member.of(System.class, "currentTimeMillis", "()J"),
            Member.of(FixedClock.class, "millis", "()J"))
        .build();
  }
}
```

## Starting it

Start the JVM with the agent and the name of that class:

```sh
java -javaagent:chlorine-agent.jar=com.example.ClockRules -cp app.jar com.example.Main
```

The build writes the agent’s jar to `agent/target/chlorine-agent-0.0.1-SNAPSHOT.jar`.

The agent can also be attached to a running JVM, which loads it through `agentmain`, and a program
that holds an `Instrumentation` can call `AgentInstaller.install(instrumentation, rules)`. Either
way, classes that are already loaded are rewritten too.

Started with `-javaagent` or attached, the agent first adds its own jar to the boot class path, so
code in any class loader can reach it. Because of that, the JVM prints a warning that class sharing
only covers boot classes.

## What it does

- **The redirected method itself:** when a class that declares a redirected method loads, the
  method’s body is replaced with a call to its replacement. Whatever reaches the method lands on the
  replacement: direct calls, reflection, method handles, lambdas and copies of the class in new
  class loaders.
- **Call sites:** in every class it sees, calls to a redirected method are rewritten, so a call to
  an instance method goes to the replacement even when the receiver overrides it, and `new` of a
  redirected constructor calls its factory. A call through a subclass that inherits the method is
  rewritten too.
- **Constants:** method handle constants and bootstrap arguments that name a redirected member are
  rewritten, which covers method references.
- **Reflection, method handles and hidden classes:** calls to `Method.invoke`,
  `Constructor.newInstance`, `Class.newInstance`, `InvocationHandler.invokeDefault`, the `Lookup`
  methods that find or unreflect methods, `resolveConstantDesc` and `resolveCallSiteDesc` go to the
  agent’s `Gate` class, which lands a redirected method on its replacement.
  `Lookup.defineHiddenClass` rewrites the class before the JVM defines it, since the JVM never shows
  hidden classes to agents.
- **JDK methods:** the JDK’s own classes aren’t changed. Their code can’t call yours, and a new body
  would apply to the whole JVM: redirecting `String.length()` that way stops even a hello world from
  starting. A rule on a JDK method such as `URL.getHost()` instead changes every way other code
  reaches it, through the call sites, constants and gate above.
- **Replacements** are found through the loader that loaded the rules, so code in a class loader
  that can’t see them, such as one with no parent, still reaches them.
- **Failing closed:** a method it can’t rewrite safely throws `LinkageError` instead of running.

The rules are records of immutable collections, the agent keeps no reference to its
`Instrumentation`, and `setAccessible` and `privateLookupIn` are refused on the agent’s own classes,
so the running program can’t change them.

## What it doesn’t cover

- **Fields:** the agent rewrites method calls, not field reads and writes. It also doesn’t limit
  reflection, so code can set another class’s private fields with `setAccessible`. Keep state you
  need to protect in a named module that doesn’t open its packages.
- **The JDK’s own calls:** code inside the JDK still runs the real method. With a rule on
  `URL.getHost()`, `URL.equals` still compares the real hosts, and JDK code that calls methods for
  you, such as `java.beans.Expression` or `ServiceLoader` creating providers, reaches the original.
- **Overrides:** a call through a subclass that overrides a redirected method runs the override.
  Calls are matched through superclasses, not through interfaces.
- **Classes it can’t find:** when a call might inherit a redirected method through a class whose
  class file can’t be found, the method throws `LinkageError`. So does a method handle constant for
  `resolveConstantDesc` on a class that isn’t the JDK’s own.
- **Method references to reflection:** a reference such as `Method::invoke` checks access as
  `MethodHandles.publicLookup()` would, not as its caller.
- **`sun.misc.Unsafe`** can change any memory, the agent’s included. Leave out the `jdk.unsupported`
  module, for example with `--limit-modules`, when that matters.
- **Replacements** must not call the method they replace, or the call comes back to the replacement.
- **Installing from code:** `AgentInstaller.install(instrumentation, rules)` leaves the agent in the
  loader that loaded it, so code in a loader that can’t see it fails with `NoClassDefFoundError`.
  Only one set of rules can be installed in a JVM.

## JVM flags

Run the JVM with these when the rules matter:

- `-XX:+DisableAttachMechanism`, so no other agent can be attached;
- `--illegal-native-access=deny`, so code can’t load native libraries.
