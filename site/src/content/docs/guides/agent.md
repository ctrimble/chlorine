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
that holds an `Instrumentation` can call `ChlorineAgent.install(instrumentation, rules)`. Either
way, classes that are already loaded are rewritten too.

## What it does

- **The redirected method itself:** when a class that declares a redirected method loads, the
  method’s body is replaced with a call to its replacement. Whatever reaches the method lands on
  the replacement: direct calls, reflection, method handles, lambdas, copies of the class in new
  class loaders and hidden classes, which the JVM never shows to agents.
- **Call sites:** in every class it sees, calls to a redirected method are rewritten, so a call to
  an instance method goes to the replacement even when the receiver overrides it, and `new` of a
  redirected constructor calls its factory.
- **Constants:** method handle constants and bootstrap arguments that name a redirected member are
  rewritten, which covers method references.
- **Failing closed:** a method it can’t rewrite safely throws `LinkageError` instead of running.

The rules are records of immutable collections and the agent keeps no reference to its
`Instrumentation`, so the running program can’t change them.

## What it doesn’t cover

- **Fields:** the agent rewrites method calls, not field reads and writes. It also doesn’t limit
  reflection, so code can set another class’s private fields with `setAccessible`. Keep state you
  need to protect in a named module that doesn’t open its packages.
- **JDK methods:** classes loaded by the boot and platform loaders aren’t rewritten, because their
  code can’t call yours. A rule on a JDK method rewrites calls to it in your classes, but
  reflection or a method handle reaches the JDK method itself.
- **Call sites by owner:** a call is rewritten when the class it names is the redirected method’s
  owner. A call through a subclass that inherits the method reaches the replaced body anyway, but
  one through a subclass that overrides it runs the override.
- **Constructors through reflection:** `Constructor.newInstance` and `Class.newInstance` still run
  a redirected constructor.
- **Replacements** must not call the method they replace, or the call comes back to the
  replacement.

## JVM flags

Run the JVM with these when the rules matter:

- `-XX:+DisableAttachMechanism`, so no other agent can be attached;
- `--illegal-native-access=deny`, so code can’t load native libraries.
