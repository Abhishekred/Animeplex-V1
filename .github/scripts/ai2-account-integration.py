"""Integrate upstream account features on AnimePlex-owned Auth, Worker and admin backend."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile

BASE = "38104196e811847549d3ec63339bbf0814e1b855"
UPSTREAM = "717a99f0e7c443a271289b6c13576755b5090958"
ORIGINAL = "70c251a4f6369816c05956496f80b6e8e9dd9295"
REPORT = Path(os.environ.get("RUNNER_TEMP", tempfile.gettempdir())) / "ai2-integration-report"
REPORT.mkdir(exist_ok=True)
SKIP = {
    "ba4cf3f", "ff94bf9", "db88177", # Old upstream VPS-only migrations/routes. Our own migration and Worker replace these.
    "871e989", "785bdcf", "66e92f3", "15dfc76", "8944841",
    "ba425cf", "c6c3398", "8e37503", "a2b8adf", # Upstream branding/release/defaults.
}
PROTECTED = [
    "lib/core/environment.dart", "lib/core/supabase/auth_route.dart",
    "lib/core/supabase/cloud_postgrest.dart", "lib/core/supabase/supabase_service.dart",
    "lib/features/auth/user_account_gate.dart", "supabase", "server/sync",
    "lib/core/admin", "lib/features/admin", "lib/features/assistant",
    "android/app/src/main/assets/yuki",
    "test/features/auth/auth_route_test.dart",
    "test/core/supabase/cloud_postgrest_vps_test.dart",
    ".github", "README.md", "assets/brand", "cloudflare",
    "lib/core/update/update_service.dart", "lib/features/update/update_dialog.dart",
]
ROOT = Path.cwd()
def git(*args, cwd=ROOT, data=None, check=True):
    p = subprocess.run(["git", *args], cwd=cwd, input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if check and p.returncode:
        raise RuntimeError(p.stderr.decode(errors="replace") + p.stdout.decode(errors="replace"))
    return p
def out(*args, cwd=ROOT):
    return git(*args, cwd=cwd).stdout.decode().strip()
def is_protected(path):
    return any(path == p or path.startswith(p + "/") for p in PROTECTED) or any(
        s in path.lower() for s in ("/yuki", "/floatingpet", "/floating_pet")
    )
def fail(stage, cwd, error):
    (REPORT / "failure.txt").write_text(stage + "\n" + str(error) + "\n")
    (REPORT / "status.txt").write_bytes(git("status", "--short", cwd=cwd, check=False).stdout)
    (REPORT / "conflicts.txt").write_bytes(git("diff", "--name-only", "--diff-filter=U", cwd=cwd, check=False).stdout)
    (REPORT / "conflict-diff.txt").write_bytes(git("diff", "--cc", cwd=cwd, check=False).stdout)
    print((REPORT / "conflicts.txt").read_text())
    print((REPORT / "conflict-diff.txt").read_text())
    raise SystemExit(stage + ": " + str(error))
def restore_path(ref, path, cwd):
    if git("cat-file", "-e", ref + ":" + path, cwd=cwd, check=False).returncode == 0:
        git("restore", "--source", ref, "--staged", "--worktree", "--", path, cwd=cwd)
    else:
        git("rm", "-f", "--ignore-unmatch", "--", path, cwd=cwd)
def restore_protected(ref, cwd):
    paths = set(git("diff", "--cached", "--name-only", "-z", ref, cwd=cwd).stdout.decode().split("\0"))
    paths |= set(git("diff", "--name-only", "--diff-filter=U", "-z", cwd=cwd).stdout.decode().split("\0"))
    for path in sorted(p for p in paths if p and is_protected(p)):
        restore_path(ref, path, cwd)

def resolve_localizations(cwd):
    import json
    import re
    for path in out("diff", "--name-only", "--diff-filter=U", cwd=cwd).splitlines():
        if not path.startswith("lib/l10n/"):
            continue
        if path.endswith(".dart") and Path(path).name.startswith("app_localizations"):
            # Derived files only; regenerate from merged ARBs after Flutter setup.
            git("checkout", "--theirs", "--", path, cwd=cwd)
            git("add", path, cwd=cwd)
            continue
        if not path.endswith((".arb", ".json", "untranslated.txt")):
            continue
        try:
            base, ours, theirs = [json.loads(out("show", f":{i}:{path}", cwd=cwd)) for i in (1,2,3)]
            missing = object()
            def merge(b, o, t):
                if o == t: return o
                if o == b: return t
                if t == b: return o
                if isinstance(b, dict) and isinstance(o, dict) and isinstance(t, dict):
                    result = {}
                    for key in dict.fromkeys([*t.keys(), *o.keys(), *b.keys()]):
                        val = merge(b.get(key, missing), o.get(key, missing), t.get(key, missing))
                        if val is not missing: result[key] = val
                    return result
                if isinstance(b, list) and isinstance(o, list) and isinstance(t, list):
                    # The untranslated report is a generated list of string keys.
                    if all(isinstance(x, str) for x in [*b,*o,*t]):
                        return [x for x in dict.fromkeys([*t,*o]) if x not in b or (x in o and x in t)]
                if isinstance(b, str) and isinstance(o, str) and isinstance(t, str):
                    if b.replace("Zangetsu","AnimePlex") == o:
                        return t.replace("Zangetsu","AnimePlex")
                raise ValueError("Nontrivial localization conflict")
            merged = merge(base, ours, theirs)
            (cwd / path).write_text(json.dumps(merged, indent=2, ensure_ascii=False) + "\n")
            git("add", path, cwd=cwd)
        except (ValueError, RuntimeError, TypeError):
            pass

def resolve_exact(path, cwd, fn):
    import re
    target = cwd / path
    if not target.exists():
        return
    text = target.read_text()
    text = re.sub(r"^<<<<<<< HEAD\n(.*?)^=======\n(.*?)^>>>>>>> .*?\n",
                  lambda m: fn(m.group(1), m.group(2)) if fn(m.group(1), m.group(2)) is not None else m.group(0),
                  text, flags=re.M | re.S)
    if "<<<<<<<" not in text:
        target.write_text(text)
        git("add", path, cwd=cwd)

def commit_tree(tree, parent, message):
    return out("commit-tree", tree, "-p", parent, "-m", message)

git("config", "user.name", "AnimePlex integration")
git("config", "user.email", "41898282+github-actions[bot]@users.noreply.github.com")
head = out("rev-parse", "HEAD")
if out("branch", "--show-current") not in ("Ai2", ""):
    raise SystemExit("Only Ai2 integration is authorized")
# First-parent commits represent the merged PR changes once, not duplicate side commits.
commits = out("rev-list", "--first-parent", "--reverse", BASE + ".." + UPSTREAM).splitlines()
if out("rev-parse", commits[0] + "^1") != BASE:
    raise SystemExit("Pinned baseline is not on upstream first-parent history")
filtered = Path(tempfile.mkdtemp(prefix="ai2-filtered-"))
git("worktree", "add", "--detach", str(filtered), BASE)
log = []
for sha in commits:
    message = out("show", "-s", "--format=%s", sha)
    if sha[:7] in SKIP:
        log.append("DEFER " + sha + " " + message)
        continue
    before = out("rev-parse", "HEAD", cwd=filtered)
    args = ["cherry-pick", "--no-commit"]
    if len(out("show", "-s", "--format=%P", sha).split()) > 1:
        args += ["-m", "1"]
    result = git(*args, sha, cwd=filtered, check=False)
    restore_protected(before, filtered)
    resolve_localizations(filtered)
    conflicts = out("diff", "--name-only", "--diff-filter=U", cwd=filtered)
    if conflicts:
        (REPORT / "replay.txt").write_text("\n".join(log))
        fail("Upstream replay conflict at " + sha, filtered, result.stderr.decode(errors="replace"))
    if result.returncode and not out("diff", "--cached", "--name-only", cwd=filtered):
        # A wholly protected or already-applied change has no remaining delta.
        log.append("NO DELTA " + sha + " " + message)
    else:
        git("commit", "--allow-empty", "-m", message, cwd=filtered)
        log.append("INCLUDE " + sha + " " + message)
    git("cherry-pick", "--quit", cwd=filtered, check=False)
    (REPORT / "replay.txt").write_text("\n".join(log) + "\n")

# Compare the complete filtered upstream tree with the original Ai snapshot
# using the pinned old main as the explicit common base. This avoids overwriting
# local additions and avoids replaying earlier partial ports twice.
ours = commit_tree(out("rev-parse", ORIGINAL + "^{tree}"), BASE, "Original Ai overlay")
candidate = Path(tempfile.mkdtemp(prefix="ai2-candidate-"))
git("worktree", "add", "--detach", str(candidate), ours)
result = git("merge", "--no-commit", "--no-ff", out("rev-parse", "HEAD", cwd=filtered), cwd=candidate, check=False)
restore_protected(ORIGINAL, candidate)
resolve_localizations(candidate)
# The original app version is retained even if upstream's version conflicts.
if "pubspec.yaml" in out("diff", "--name-only", "--diff-filter=U", cwd=candidate).splitlines():
    import re
    p = "pubspec.yaml"
    original = out("show", ORIGINAL + ":" + p)
    resolve_exact(p, candidate, lambda left, right: left if left.strip().startswith("version:") and right.strip().startswith("version:") and len(left.strip().splitlines()) == len(right.strip().splitlines()) == 1 else None)

# Reviewed overlapping hunks from the pinned original Ai and filtered upstream.
# Keep app ID, admin selection and catalogue fallback, donation suppression,
# and Yuki integration while adding the new remote and playback APIs.
resolve_exact("android/app/build.gradle.kts", candidate,
    lambda l,r: r.replace('applicationId = "com.spyou.watch_app"', 'applicationId = "com.animeplex_v1"') if 'applicationId = "com.animeplex_v1"' in l and "testInstrumentationRunner" in r else None)
resolve_exact("android/app/src/main/AndroidManifest.xml", candidate,
    lambda l,r: l+r if ("MODIFY_AUDIO_SETTINGS" in l and "BLUETOOTH_SCAN" in r) or ("YukiService" in l and "RemoteConnectionService" in r) else None)
manifest = candidate / "android/app/src/main/AndroidManifest.xml"
if "<<<<<<<" not in manifest.read_text():
    text = manifest.read_text()
    text = text.replace('        <intent><action android:name="android.intent.action.TTS_SERVICE"/></intent>\n', "")
    manifest.write_text(text)
    git("add", "android/app/src/main/AndroidManifest.xml", cwd=candidate)
def main_activity(l,r):
    if "ExtensionDonationDialogs.install" in l and "AudioServicePlugin.getFlutterEngine" in r:
        return l+r
    if "animeplex/yuki" in l and "configuredEngine" in r and "CompanionReceiver.channel" in r:
        # The audio_service cached engine already registers generated plugins.
        # Finish the companion handler, then keep the custom assistant channel.
        return r+"        }\n"+l[l.index("        val assistant ="):]
    return None
resolve_exact("android/app/src/main/kotlin/com/spyou/watch_app/MainActivity.kt", candidate, main_activity)
resolve_exact("android/app/src/main/kotlin/com/spyou/watch_app/PhonePlayerActivity.kt", candidate,
    lambda l,r: l.replace("30_000L", "65_000L") if "EXTRA_CATALOGUE_FALLBACK" in l and "65_000L" in r else None)
def tv_activity(l,r):
    if "EXTRA_CATALOGUE_FALLBACK" in l and "65_000L" in r:
        return l.replace("30_000L","65_000L")
    if "EXTRA_CATALOGUE_FALLBACK" in l and "fun nextUntried()" in r and "fun settle(next: Int)" in r:
        return r.replace("        handler.postDelayed(timeout, 30_000L)\n", l[:l.index("        fetchSources {")],1)
    return None
resolve_exact("android/app/src/main/kotlin/com/spyou/watch_app/TvPlayerActivity.kt", candidate, tv_activity)
resolve_exact("android/app/src/main/kotlin/com/spyou/watch_app/cloudstream/PluginHost.kt", candidate,
    lambda l,r: l[:l.index("            val registered =")]+r if "PhisherDonationBlocker.suppressManager" in l and "registeredCount" in r else None)
resolve_exact("ios/Runner/Info.plist", candidate,
    lambda l,r: l+r if "<string>animeplex</string>" in l and "<string>zangetsu-remote</string>" in r else None)
def home_source(l,r):
    if "UserRuntimeControls.maySelect" in l and "HomeCataloguePrefs.sourceIdFor(mode)" in r:
        return l[:l.index("    if (sourceId == _sourceCatalogueSourceId)")]+r+"    // Keep the playback and Home source aligned on explicit selection.\n    sl<ActiveSourceCubit>().setSource(sourceId);\n"
    return None
resolve_exact("lib/features/home/home_screen.dart", candidate, home_source)
resolve_exact("lib/features/home/source_catalogue_home_content.dart", candidate,
    lambda l,r: l if "final occurrences" in l and "final seen" in r else None)
# The About page's upstream donation links remain disabled, as on AnimePlex.
resolve_exact("lib/features/settings/settings_about.dart", candidate,
    lambda l,r: l if not l.strip() and ("ContributorsScreen" in r or "DonateScreen" in r) else None)
def shell(l,r):
    if "_toggleAnimeMovieCatalogue" in l and "void _onTabSelected(DockTab tab, [BuildContext? originContext])" in r:
        return l.replace("void _onTabSelected(DockTab tab) {","void _onTabSelected(DockTab tab, [BuildContext? originContext]) {")
    if "movieToggleNext" in l and "profileTabKey" in r:
        return l+r
    if "ValueChanged<DockTab> onSelected" in l and "void Function(DockTab, [BuildContext? originContext]) onSelected" in r:
        return r+"  final bool movieToggleNext;\n"
    return None
resolve_exact("lib/features/shell/root_shell.dart", candidate, shell)
def main_dart(l,r):
    if "AdminControlsSync.refresh()" in l and "_resumeWork = Timer" in r:
        return r.replace("        _syncOnResume();\n","        _syncOnResume();\n        unawaited(AdminControlsSync.refresh());\n")
    if "completeOnboardingSilently" in l and "CompanionCatalogue.bind()" in r:
        return l+"    }\n"+r
    return None
resolve_exact("lib/main.dart", candidate, main_dart)

# Profile ownership requires the new CloudStream imports.
resolve_exact("lib/core/provider/cloudstream_provider.dart", candidate,
    lambda l,r: r if not l.strip() and "profile_scope.dart" in r and "profile_sources.dart" in r else None)
# AnimePlex intentionally replaced onboarding with its own splash/guest flow.
# The new forgot-password dialog is in auth_screens.dart (the actual login).
# Do not resurrect the unused upstream onboarding page.
p = "lib/features/onboarding/onboarding_pages.dart"
if p in out("diff", "--name-only", "--diff-filter=U", cwd=candidate).splitlines():
    restore_path(ORIGINAL, p, candidate)

if out("diff", "--name-only", "--diff-filter=U", cwd=candidate):
    fail("Full three-way integration requires conflict resolution", candidate, result.stderr.decode(errors="replace"))
if result.returncode:
    print(result.stderr.decode(errors="replace"))
# Keep original AnimePlex version; do not adopt an upstream release number.
original_pubspec = out("show", ORIGINAL + ":pubspec.yaml")
pubspec = candidate / "pubspec.yaml"
import re
version = re.search(r"^version: .+$", original_pubspec, re.M)
if version:
    pubspec.write_text(re.sub(r"^version: .+$", version.group(), pubspec.read_text(), flags=re.M))
    git("add", "pubspec.yaml", cwd=candidate)
# Preserve the integration workflow itself from the current Ai2 head.
for path in out("ls-tree", "-r", "--name-only", head, "--", ".github", "cloudflare").splitlines():
    restore_path(head, path, candidate)
for path in out("diff", "--cached", "--name-only", ORIGINAL, cwd=candidate).splitlines():
    if is_protected(path) and not path.startswith((".github/", "cloudflare/")):
        fail("Protected path changed", candidate, path)
# Apply the AnimePlex-specific routing and regression fix to the merged source.
git("apply", "--index", str(ROOT / ".github/scripts/ai2-account-sync.patch"), cwd=candidate)
tree = out("write-tree", cwd=candidate)
sha = commit_tree(tree, head, "Ai2: integrate Profile, Account, source ownership and notification sync using AnimePlex infrastructure")
git("update-ref", "refs/heads/ai2-candidate", sha)
git("checkout", "--detach", sha)
(REPORT / "candidate.txt").write_text(sha + "\n")
print("Candidate:", sha)
