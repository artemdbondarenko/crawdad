# ADR-0005: Licenses of dependencies and build tools

- **Status:** Accepted; amended by [ADR-0015](0015-desktop-app.md) (the Electron runtime, decision 4)
  and by [ADR-0017](0017-voice-input.md) (weights of models, decision 6)
- **Date:** 2026-10-27
- **Supersedes:** decision 3 of [ADR-0003](0003-api-key-adapters.md)

## Context

[ADR-0003](0003-api-key-adapters.md) required all libraries to use permissive licenses, with no
copyleft. Taken literally, that rule also covers tools that are only used to build and test the
project. The standard Java testing and coverage tools, JUnit and JaCoCo, are licensed under the
Eclipse Public License 2.0, a weak copyleft license, and an automated license check following the
rule as written would reject them.

What the rule has to protect is narrower: publishing and distributing Crawdad's source code and
builds must not infringe anyone's rights or impose anyone else's license terms on Crawdad.
Copyleft obligations arise when the licensed work is distributed. The EPL-2.0 defines "Distribute"
as distributing or making available a copy, and attaches its requirements to that act. Tools that
only run during the build, and are neither modified nor shipped, are not distributed.

## Decision

1. **What ships.** Every dependency that ends up in what Crawdad distributes, such as runtime
   libraries of the service and production dependencies of the clients, must use a permissive
   license: MIT, BSD-2-Clause, BSD-3-Clause, Apache-2.0, ISC or similar. No copyleft.

2. **Build and test tools.** Tools and dependencies used only to build and test the project, and
   not shipped, may use any open source license, including copyleft licenses such as EPL-2.0,
   LGPL or GPL, provided they are used unmodified.

3. **The Java platform.** OpenJDK is allowed under GPLv2 with the Classpath Exception, because the
   exception explicitly permits code that uses the platform to be released under any license. Any
   distributed build that includes platform components ships their license texts.

4. **The Electron runtime.** The desktop app ([ADR-0015](0015-desktop-app.md)) contains the runtime
   of Electron. Electron itself is under MIT, but its Chromium and FFmpeg contain code under the LGPL.
   The runtime is allowed as an exception, on three conditions: it is the official build, unmodified;
   its license files stay next to the app wherever the app is built or distributed; the README links
   to the sources of Electron, Chromium and FFmpeg. The exception covers the runtime only, not other
   dependencies of the app. What Electron itself offers to set in a build, such as its fuses, the name
   and the icon of the app, is not a modification: no code under the LGPL changes.

5. **Enforcement.** The automated license check in the build covers runtime and production
   dependencies, fails on any license outside the allow-list, and lists the Java platform and the
   Electron runtime as explicit exceptions. Test and build scopes are not checked.

6. **Weights of models.** A model that Crawdad ships or installs for the owner must have weights under a
   license decision 1 allows. The same holds for an engine it installs. The command that installs them
   names the licenses and keeps their texts next to the files. The automated check does not see them; the
   pull request that changes a model or an engine names its license.

   The engine of voice input ([ADR-0017](0017-voice-input.md)) contains onnxruntime, which is under MIT but
   lists the library Eigen, under the MPL-2.0, among its third-party components. The MPL-2.0 covers the files of
   Eigen only and puts no terms on Crawdad's code. Code under the MPL-2.0 inside an engine is allowed as an
   exception, on three conditions: the engine is an official build, unmodified; the text of the license stays
   next to the installed files; and if Crawdad ever distributes the engine itself, instead of downloading it
   from its authors at the owner's command, it says where the sources of that code are. The exception covers
   no other copyleft license. A pull request that changes the version of an engine checks its list of
   third-party components again.

## Consequences

- JUnit, JaCoCo and similar tools can be used as build and test dependencies.
- Moving a dependency from a test scope to a runtime scope is a licensing decision: the check will
  catch a copyleft license at that moment.
- Copyleft source code is never copied into the repository, whatever it is used for.
- The npm package `electron` declares only MIT, so the check cannot see the LGPL code inside the
  runtime. The exception is written down here instead.
- A new version of an engine that brings in code under another copyleft license, such as the LGPL, needs a
  new decision before Crawdad installs it.

## Sources

Checked on 2026-10-27:

- [Eclipse Public License 2.0](https://www.eclipse.org/legal/epl-2.0/): definition of "Distribute";
  section 3, requirements when a Contributor Distributes the Program.
- [ASF 3rd Party License Policy](https://www.apache.org/legal/resolved.html): *"using a GPL'ed tool
  during the build is okay, but including GPL'ed source code is not"*.
- [OpenJDK: GPLv2 with the Classpath Exception](https://openjdk.org/legal/gplv2+ce.html).
- [Electron 45.8.2](https://github.com/electron/electron/releases/tag/v45.8.2): `LICENSE` and
  `LICENSES.chromium.html` in the archive of the runtime (checked on 2026-12-20).
- [Mozilla Public License 2.0](https://www.mozilla.org/en-US/MPL/2.0/): sections 3.1 to 3.3, what
  distributing the covered files requires, and that a larger work may have other terms (checked on 2026-12-22).
- [onnxruntime 1.28.2](https://github.com/microsoft/onnxruntime/blob/v1.28.2/ThirdPartyNotices.txt):
  `ThirdPartyNotices.txt` lists Eigen under the MPL-2.0 (checked on 2026-12-22).
