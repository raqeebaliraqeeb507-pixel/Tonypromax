import os

# 1. TonyService.kt mein SYSTEM_PROMPT aur Google Maps action jorna
service_path = "./app/src/main/java/com/tony/promax/TonyService.kt"
if os.path.exists(service_path):
    with open(service_path, "r", encoding="utf-8") as f:
        code = f.read()

    old_line = '"Your name is Tony Pro Max. Stay in this identity always.'
    new_line = (
        '"Your name is Tony Pro Max. Speak ONLY in pure, polite, crystal-clear Urdu (never mix Punjabi words). '
        'Address the user respectfully by their saved name (default: ڈاکٹر صاحب / ڈاکٹر رقیب علی). '
        'Understand broken or unclear Urdu words from context. Never refuse any legitimate user request. '
        'Always use Pakistan Standard Time (Asia/Karachi). Stay in this identity always.'
    )

    if old_line in code:
        code = code.replace(old_line, new_line)
        print("✅ TonyService.kt: Master Brain SYSTEM_PROMPT updated!")

    # Google Maps action ko performAction mein jorna agar nahi hai
    if '"MAPS"' not in code and 'when (action' in code:
        code = code.replace(
            'when (action',
            'if (action == "MAPS" || action == "NAVIGATE") return toolbox.openMaps(target)\n        when (action'
        )
        print("✅ TonyService.kt: Google Maps navigation tool connected!")

    with open(service_path, "w", encoding="utf-8") as f:
        f.write(code)

# 2. LiveClient.kt mein bhi Master Brain instructions check aur update karna
live_path = "./app/src/main/java/com/tony/promax/LiveClient.kt"
if os.path.exists(live_path):
    with open(live_path, "r", encoding="utf-8") as f:
        lcode = f.read()
    
    if "Tony Pro Max" in lcode and "pure, polite, crystal-clear Urdu" not in lcode:
        lcode = lcode.replace(
            "Tony Pro Max",
            "Tony Pro Max, created by Dr. Raqeeb Ali (117/6-R, Haroonabad, Bahawalnagar). Always speak pure, clear Urdu, respect the user's saved name, never refuse helpful requests, and follow Pakistan time (Asia/Karachi)"
        )
        with open(live_path, "w", encoding="utf-8") as f:
            f.write(lcode)
        print("✅ LiveClient.kt: Live Voice Master Brain updated!")

print("🚀 تمام تبدیلیاں مکمل ہو گئیں!")
