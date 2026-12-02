PATH = r"C:\Users\orson.JOON\Tools\iqbot-app\src\nl\iqbot\control\MainActivity.java"
src = open(PATH, encoding="utf-8").read()
rep = []

def patch(old, new, label):
    global src
    if old not in src:
        rep.append("MISSING: " + label)
        return
    src = src.replace(old, new, 1)
    rep.append("ok: " + label)

# the files section sits with Programs, which is where it is used
patch("        buildProgramsSection(root);",
      "        buildFilesSection(root);\n\n        buildProgramsSection(root);",
      "call buildFilesSection")

BODY = open(r"C:\Users\orson.JOON\Tools\iqbot-app\filesui.txt", encoding="utf-8").read()
last = src.rstrip()
if last.endswith("}"):
    src = last[:-1].rstrip("\n") + "\n" + BODY + "}\n"
    rep.append("ok: appended files UI")
else:
    rep.append("MISSING: closing brace")

open(PATH, "w", encoding="utf-8", newline="\n").write(src)
for r in rep:
    print(r)
