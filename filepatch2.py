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

# Without CAP_TRANSFER the robot ignores the file chunks altogether.
patch("        int want = Proto.CAP_INTERNAL | Proto.CAP_VIDEO;",
      "        int want = Proto.CAP_INTERNAL | Proto.CAP_VIDEO | Proto.CAP_TRANSFER;",
      "request the transfer capability")

patch('            log("Robot accepted VIDEO capability");',
      '            log("Robot accepted VIDEO capability");\n'
      '        }\n'
      '        if ((capabilityMask & Proto.CAP_TRANSFER) == 0) {\n'
      '            log("Robot did not grant TRANSFER - the file tools will not work");\n'
      '        } else {\n'
      '            log("Robot accepted TRANSFER capability");',
      "log whether transfer was granted")

open(PATH, "w", encoding="utf-8", newline="\n").write(src)
for r in rep:
    print(r)
