PATH = r"C:\Users\orson.JOON\Tools\iqbot-app\src\nl\iqbot\control\IqbotClient.java"
src = open(PATH, encoding="utf-8").read()
rep = []

def patch(old, new, label):
    global src
    if old not in src:
        rep.append("MISSING: " + label)
        return
    src = src.replace(old, new, 1)
    rep.append("ok: " + label)

patch("import java.util.UUID;",
      "import java.util.ArrayList;\nimport java.util.List;\nimport java.util.UUID;",
      "imports")

patch("    private static final int VIDEO_TIMEOUT_MS = 6000;",
      "    private static final int VIDEO_TIMEOUT_MS = 6000;\n"
      "    private static final int FILE_TIMEOUT_MS = 8000;\n"
      "    private static final int FILE_WRITE_TIMEOUT_MS = 20000;",
      "timeouts")

BODY = open(r"C:\Users\orson.JOON\Tools\iqbot-app\filesection.txt", encoding="utf-8").read()
last = src.rstrip()
if last.endswith("}"):
    src = last[:-1].rstrip("\n") + "\n" + BODY + "}\n"
    rep.append("ok: appended file-transfer section")
else:
    rep.append("MISSING: closing brace")

open(PATH, "w", encoding="utf-8", newline="\n").write(src)
for r in rep:
    print(r)
