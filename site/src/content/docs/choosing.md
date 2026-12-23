---
title: Sandbox or agent
description: Chlorine applies rules two ways, through a sandbox class loader or through a Java agent. Here is how they differ.
---

Chlorine comes two ways. Both rewrite method calls as classes load, and they differ in what they
reach and what they protect.

- **The sandbox** is a class loader. Code you load through it is rewritten and trapped: it can’t
  get around the rules by creating its own class loaders, defining classes from bytes or using
  reflection and method handles. It is in `chlorine-asm` and uses [ASM](https://asm.ow2.io) 9.
- **The agent** is a `java.lang.instrument` agent. Start the JVM with it, or attach it to a running
  JVM, and its rules apply to every class the JVM loads, from any class loader. It is in
  `chlorine-agent` and uses only the JDK’s class-file API, `java.lang.classfile`.

| | Sandbox | Agent |
| --- | --- | --- |
| Applies to | Code you load through it | Every class the JVM loads |
| Started by | Your program, at run time | `-javaagent`, or attaching to a running JVM |
| Reflection and method handles | Sealed: they land on the replacement | Sent through the agent’s gate: they land on the replacement, JDK methods included |
| New class loaders and hidden classes | Rewritten through the sandbox | Every loader is rewritten, and hidden classes are rewritten before they are defined |
| Limits what code can see | Yes: only shared packages and `java.base` | No |
| Rule features | Redirect, deny, rebase, forbid, raw ASM | Redirect |

## Pick the sandbox when

- you run code you don’t trust and want it to stay inside the rules;
- you want to deny calls, not only redirect them;
- you need to change superclasses, forbid packages or write a raw ASM visitor.

## Pick the agent when

- the rules should apply to a whole application, every library included;
- you can choose the JVM’s flags;
- the code is yours, or the JVM itself is your boundary.

There is also a lighter option on the class loader side: the
[rewriting class loader](/chlorine/guides/rewriting-class-loader/) applies rules to the classes it
defines but doesn’t trap them.
