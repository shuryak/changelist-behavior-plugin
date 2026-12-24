"""Create a disposable, indexed Git project for the sandbox IDE."""
import subprocess
import sys
from pathlib import Path
from xml.sax.saxutils import quoteattr

root = Path(sys.argv[1]).resolve()
if root.name != "fixture" or root.parent.name != "ideTest":
    raise SystemExit("Expected the Gradle ideTest fixture path")


def git(*args):
    subprocess.run(["git", *args], cwd=root, check=True)


(root.parent / "passed").unlink(missing_ok=True)
root.mkdir(parents=True, exist_ok=True)
idea = root / ".idea"
idea.mkdir(exist_ok=True)
(idea / "workspace.xml").unlink(missing_ok=True)
(idea / "vcs.xml").write_text("""<project version="4">
  <component name="VcsDirectoryMappings"><mapping directory="$PROJECT_DIR$" vcs="Git"/></component>
</project>""")
(idea / "modules.xml").write_text("""<project version="4">
  <component name="ProjectModuleManager"><modules>
    <module fileurl="file://$PROJECT_DIR$/fixture.iml" filepath="$PROJECT_DIR$/fixture.iml" />
  </modules></component>
</project>""")
(root / "fixture.iml").write_text("""<module type="JAVA_MODULE" version="4">
  <component name="NewModuleRootManager">
    <content url="file://$MODULE_DIR$">
      <sourceFolder url="file://$MODULE_DIR$/src" isTestSource="false" />
    </content>
    <orderEntry type="sourceFolder" forTests="false" />
  </component>
</module>""")
src = root / "src"
src.mkdir(exist_ok=True)
caller = src / "Caller.java"
target = src / "Target.java"
caller.write_text("class Caller {}\n")
target.write_text("class Target {}\n")
(src / "Unchanged.java").write_text("class Unchanged {}\n")
if not (root / ".git").exists():
    git("init", "-q", "-b", "main")
    git("add", "src")
    git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
        "commit", "--no-gpg-sign", "-qm", "Initial files")

# Start with a partly staged file and an unstaged sibling, even after an interrupted run.
caller.write_text("class Caller {\n    int first() { return Target.value(); }\n}\n")
git("add", "--", "src/Caller.java", "src/Target.java")
untracked = ("file[1].txt", "file1.txt", "src/one.txt", "src/sub/two.txt")
(src / "sub").mkdir(exist_ok=True)
for name in untracked:
    (root / name).write_text("Untracked\n")
git("--literal-pathspecs", "reset", "--quiet", "--", *untracked)

caller.write_text("""class Caller {
    int first() { return Target.value(); }
    int second() { return Target.value(); }
    Unchanged fallback;
}
""")
# Put the declaration on line 28 to check the diff scroll target.
target.write_text("class Target {\n" + "\n" * 26 + """    static int value() { return 1; }
    int local() { return 2; }
    int first() { return local(); }
    int second() { return local(); }
}
""")

# Only this generated fixture is trusted in the isolated UI test profile.
options = root.parent / "sandbox/config_ideTest/options"
options.mkdir(parents=True, exist_ok=True)
(options / "trusted-paths.xml").write_text(f"""<application>
  <component name="Trusted.Paths">
    <option name="TRUSTED_PROJECT_PATHS">
      <map><entry key={quoteattr(str(root.resolve()))} value="true" /></map>
    </option>
  </component>
</application>""")
