# 1. MainActivity.kt mein duplicate 'val prefs' theek karna
main_path = "./app/src/main/java/com/tony/promax/MainActivity.kt"
with open(main_path, "r", encoding="utf-8") as f:
    mcode = f.read()

mcode = mcode.replace('val prefs = getSharedPreferences("tony_prefs", MODE_PRIVATE)', 'val userPrefs = getSharedPreferences("tony_prefs", MODE_PRIVATE)')
mcode = mcode.replace('prefs.getString("user_name"', 'userPrefs.getString("user_name"')
mcode = mcode.replace('prefs.edit().putString("user_name"', 'userPrefs.edit().putString("user_name"')

with open(main_path, "w", encoding="utf-8") as f:
    f.write(mcode)
print("✅ MainActivity.kt fixed!")

# 2. TonyService.kt mein 'if' syntax error theek karna
service_path = "./app/src/main/java/com/tony/promax/TonyService.kt"
with open(service_path, "r", encoding="utf-8") as f:
    scode = f.read()

old_str = 'if (action == "MAPS" || action == "NAVIGATE") return toolbox.openMaps(target)\n        when (action'
new_str = 'when (action) {\n            "MAPS", "NAVIGATE" -> return toolbox.openMaps(target)\n        }\n        when (action'

if old_str in scode:
    scode = scode.replace(old_str, new_str)
    print("✅ TonyService.kt fixed!")

with open(service_path, "w", encoding="utf-8") as f:
    f.write(scode)
