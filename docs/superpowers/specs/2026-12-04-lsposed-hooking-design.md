# Design: revive LiveBlur hooking as part of the module (Option B)

Date: 2026-12-04
Status: draft, pending builder check and human approval
Chosen by: human, from two approaches laid out in conversation

## Intent and why

v1.0.6 turns blur on from `system.prop` and the app can flip the switch live
(approaches A + C). Both are confirmed working on the device:

```
ro.surface_flinger.supports_background_blur = 1
debug.renderengine.blur_algorithm            = gaussian
```

Blur still does not render. By elimination the remaining gate is Samsung's
in-process layer — `CoreRune` / `SemFloatingFeature` static state inside the
SystemUI process — which no shell command can reach. The design doc for A + C
named exactly this condition as the trigger for revisiting that layer.

The human chose to revive what the original LiveBlur LSPosed module did, folded
into the current module so that installing our ZIP installs the app that both
hooks SystemUI and holds the settings.

## Goals

- Background blur renders in One UI after setup.
- Our single ZIP still installs everything of ours: `customize.sh` already
  installs `app.apk`, and that APK becomes both the settings app and the
  Xposed module. No change to the one-ZIP distribution rule.
- The result is verifiable from evidence, not from "it feels blurrier":
  the hook logs what it did, and blur either appears or it does not.

## Non-goals

- Bundling Zygisk Next or LSPosed inside our ZIP. They are other projects'
  binaries; redistributing them makes their versioning and licensing ours, and
  an auto-downloader in `customize.sh` would need network and trust we have not
  asked for. They stay two separate ZIPs the human installs.
- Modifying or replacing the SystemUI APK. Magic mount overlays files; it does
  not rewrite a signed system app.
- Touching `cameraserver`, or anything outside this repo.
- Building on the phone. CI remains the only compile gate.

## Anti-goals (failure even if it technically works)

- A module that silently does nothing. Every hook attempt logs its outcome; a
  missing field is reported, never swallowed.
- A setup that breaks on the next One UI update without telling anyone. The
  flag names are expected to drift (they already have — see below), so the
  design treats them as a list to try and report, not a constant to trust.
- Adding a framework dependency the human did not knowingly accept. They chose
  B after being told it costs three ZIPs and one scope toggle.

## Constraints

- Build only on GitHub Actions; never compile locally (no Android SDK, no
  Gradle on the phone).
- `dependencyResolutionManagement` sets `FAIL_ON_PROJECT_REPOS`, so no new
  Maven repository may be added for the Xposed API. Compile-time stubs must be
  local sources.
- Stubs must never be packaged into `classes.dex`: they would shadow the real
  API at runtime and LSPosed rejects the module. `compileOnly` is mandatory,
  and the old code documents that a signature mismatch here causes
  `NoSuchMethodError` at dex resolution.
- Release only on tags starting with `v` and containing no `-`.
- No `su`/root command without confirming with the human first;
  `killall surfaceflinger` only after explicit confirmation, and never in
  `customize.sh`.
- Module must stay systemless: no `/system`, `/vendor`, `/product`,
  `/system_ext`, `/odm` paths in the ZIP (CI asserts this).

## Approaches considered

**A — overlay `/system/etc/floating_feature.xml` via magic mount.** The key
`3D_SURFACE_TRANSITION_FLAG` is absent from that file today (only
`SEC_FLOATING_FEATURE_GRAPHICS_SUPPORT_CAPTURED_BLUR` and
`..._PARTIAL_BLUR` are present, both TRUE). If `CoreRune` derives its flags
from that file at clinit, adding the key would be enough — one ZIP, no
framework, and the file is already correct from boot, which would also remove
the timing problem that forced the original code to use `Unsafe`.
**Not chosen.** The human picked B. A remains a legitimate fallback if B's
`getBoolean` hook turns out to be the only thing needed, and it is not thrown
away by anything here.

**B — LSPosed module, as original LiveBlur did.** Chosen.

## What B requires from the human

Three ZIPs installed through the KernelSU manager, in this order:

1. Zygisk Next — provider, because KernelSU does not ship Zygisk
2. LSPosed — the framework that loads our module
3. `wont-be-scamsunged.zip` — ours; installs the app

Then once: open LSPosed manager → enable our module → set scope to
`com.android.systemui` → reboot.

## Parts of the how, as decided

### Compile-time Xposed API

Local stub sources, compiled in CI to `build/stubs.jar`, consumed as
`compileOnly files("$rootDir/build/stubs.jar")` — the exact pattern the
original LiveBlur used, restored from git history at `7b88095^`. Forced by
`FAIL_ON_PROJECT_REPOS`; also keeps CI free of a third-party repository.

CI step restored verbatim from the old workflow:

```yaml
- name: Compile Xposed API stubs (compile-only)
  run: |
    mkdir -p build/stub-classes
    javac --release 11 -d build/stub-classes $(find stubs -name '*.java')
    jar cf build/stubs.jar -C build/stub-classes .
```

Four stub files, restored from `7b88095^:stubs/`:
`IXposedHookLoadPackage`, `XC_MethodHook`, `XposedHelpers`,
`callbacks/XC_LoadPackage`.

### The hook

One Kotlin class in the existing app module implementing
`IXposedHookLoadPackage`, registered through `assets/xposed_init`. It returns
immediately unless the loaded package is `com.android.systemui`.

Two mechanisms, mirroring the original, because they solve different problems:

1. **Hook `SemFloatingFeature.getBoolean(String)`** and return `true` for keys
   containing `3D_SURFACE_TRANSITION_FLAG`. Verified still present in
   SystemUI's dex (`classes.dex`, `classes2.dex`), so this target is current.
   This covers reads that happen after the hook installs.

2. **Force the CoreRune blur flags directly.** The original did this because
   `CoreRune.<clinit>` runs during zygote preload — before any app hook can
   take effect — so by the time `getBoolean` is hooked the flags are already
   `false`. Reflection first, then `sun.misc.Unsafe` for `static final`
   fields, exactly as before.

   The original field names `FW_WINDOW_BLUR_SUPPORTED` and
   `FW_STACKED_BLUR_SUPPORTED` **no longer exist** in One UI 8's SystemUI (the
   `FW_` namespace is now transitions and foldables). Candidates found in the
   dex, in the order they will be tried:

   - `CROSS_WINDOW_BLUR_SUPPORTED` (only in `classes3.dex`)
   - `GPU_BLUR_SUPPORTED`
   - `WINDOW_BLUR_SUPPORTED`
   - the two original names, kept so the code still works if a build reverts

   Each attempt logs whether the field was found and whether the write
   stuck. This list is expected to be wrong in some detail; the design accepts
   that and makes the wrongness visible rather than guessing once and shipping
   silence.

### Evidence

The hook logs under one tag with the lines a reader needs:
hook installed, which fields were found, which were forced to `true`, and any
failure with its exception. Verification is `logcat` filtered on that tag
after a reboot, plus the visual check that blur appears.

The app cannot read SystemUI's process state, so no status row claims the
hook is active — the app shows what it can actually see (props, algorithm,
switch) and the README points at logcat for the rest. A status row that says
"hook: active" without a way to know it would be a lie in the UI.

### Manifest and scope

- `assets/xposed_init` naming the hook class
- Application metadata: `xposedmodule`, `xposeddescription`,
  `xposedminversion`
- `res/values/arrays.xml` with `xposed_scope` = `com.android.systemui`
  (the same mechanism original LiveBlur used; LSPosed still reads it)

### Documentation

README gains an install section covering: the three ZIPs in order, the scope
toggle, the reboot, and how to verify with logcat. It states plainly that
blur not appearing after this means the flag list needs updating for that One
UI build.

### Release

`v1.1.0` — new capability, no breaking change to the module's contents.
Version and versionCode are rewritten by CI from the tag, as today.

## Known unknowns, and how the plan will close them

1. **Which CoreRune field actually gates blur on this build.** Closed by
   reading logcat after the first attempt: the hook reports each candidate it
   found and forced. If none exist, that is the answer, and the plan has a
   next step rather than a shrug.
2. **Whether the `getBoolean` hook fires early enough to matter.** The
   original's own comment says it does not, which is why mechanism 2 exists.
   Logcat shows whether either mechanism reported success.
3. **Whether Zygisk Next + LSPosed load at all on this KernelSU / Android 16
   build.** Closed by the human during setup — if LSPosed's manager does not
   show our module, nothing downstream can be tested, and that is reported as
   the blocking result, not worked around.

## If the first attempt fails

The pivot is committed here rather than improvised after a disappointing
reboot. Approach A — overlay `/system/etc/floating_feature.xml` to add the
missing `3D_SURFACE_TRANSITION_FLAG` key — attacks the same gate at its
source, needs no framework, and is not invalidated by anything in B. It is the
fallback under either of these conditions:

- logcat shows no candidate CoreRune field found or forced, or `Unsafe`
  cannot write the finals on this ART build; or
- LSPosed never loads our module at all (Zygisk Next / LSPosed not running on
  this KernelSU build), so nothing in B can be tested.

A failing B does not block A, and choosing B did not spend A. What would be
wrong is reaching that point and only then asking what to do.

## What's left to the builder

Everything implementation-side: the exact file list, the ordering, and the
verification commands per step. That is the plan, written after this document
is approved.

## Decisions recorded as mine, not the human's

- **Zygisk provider: Zygisk Next.** Most widely used and the original author
  of the ZN API. ReZygisk is the open-source alternative and is named in the
  README as the fallback; NeoZygisk exists and is not documented, to keep the
  instructions to one clear path.
- **Hook written in Kotlin**, matching the app it lives in, rather than
  restoring the Java file wholesale.
- **Flag candidates tried as a list with logging**, rather than picking one
  name — because picking one means shipping a silent failure if the pick is
  wrong, and the names demonstrably drift.

## Decisions recorded as the human's

- **LSPosed source: `@LSPosedArchives`**, the official LSPosed CI-builds
  channel linked from the official `@LSPosed` channel (lsposed.org). Chosen by
  the human, superseding the JingMatrix fork this draft originally named —
  the original `LSPosed/LSPosed` releases stopped, so official CI builds are
  what the project itself distributes now.

  Two properties of that source are carried here because they shape how much
  the first test can be trusted, both quoted from the channel's own
  disclaimer:

  - CI builds are "built automatically on every push to the primary branch…
    extremely unstable and only for testing and bugreport".
  - Debug builds have telemetry.

  Consequence for this plan: if the hook test fails, the first question is
  whether our module failed or an unstable zygote-level framework did. The
  verification steps must distinguish those, and a failure is not by itself
  evidence that the hook is wrong. This is a known risk the human accepted
  knowingly, not a gap in the design.
