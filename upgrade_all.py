import os

# 1. TonyTools.kt mein Pakistan TimeZone (Asia/Karachi) aur Google Maps shamil karna
tools_path = "./app/src/main/java/com/tony/promax/TonyTools.kt"
if os.path.exists(tools_path):
    with open(tools_path, "r", encoding="utf-8") as f:
        code = f.read()
    
    # Pakistan Timezone lagana
    code = code.replace(
        "val c = Calendar.getInstance()",
        'val c = Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Karachi"))'
    )
    
    # Google Maps Navigation function shamil karna agar nahi hai
    if "fun openMaps" not in code:
        maps_func = '''
    fun openMaps(destination: String): String? {
        return try {
            val uri = android.net.Uri.parse("google.navigation:q=" + android.net.Uri.encode(destination))
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (start(i)) null else {
                val web = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://google.com" + android.net.Uri.encode(destination))).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (start(web)) null else "گوگل میپس نہیں کھل سکا۔"
            }
        } catch (e: Exception) { "نیویگیشن شروع کرنے میں مسئلہ آیا۔" }
    }
'''
        idx = code.rfind("class TonySpeaker")
        if idx != -1:
            last_brace = code.rfind("}", 0, idx)
            code = code[:last_brace] + maps_func + "\n}\n\n" + code[idx:]
            
    with open(tools_path, "w", encoding="utf-8") as f:
        f.write(code)
    print("✅ TonyTools.kt updated (Asia/Karachi Time + Google Maps)")

# 2. MainActivity.kt mein User Name Box shamil karna
main_path = "./app/src/main/java/com/tony/promax/MainActivity.kt"
if os.path.exists(main_path):
    with open(main_path, "r", encoding="utf-8") as f:
        mcode = f.read()
    
    if "userNameInput" not in mcode and "layout.addView(apiInput)" in mcode:
        name_box_code = '''
        val prefs = getSharedPreferences("tony_prefs", MODE_PRIVATE)
        val userNameInput = android.widget.EditText(this).apply {
            hint = "اپنا نام لکھیں (خالی چھوڑنے پر ڈاکٹر رقیب علی)"
            setText(prefs.getString("user_name", ""))
        }
        val saveNameBtn = Button(this).apply {
            text = "نام محفوظ کریں (SAVE NAME)"
            setOnClickListener {
                val nm = userNameInput.text.toString().trim()
                prefs.edit().putString("user_name", nm).apply()
                android.widget.Toast.makeText(this@MainActivity, if (nm.isEmpty()) "نام ڈاکٹر رقیب علی سیٹ ہو گیا" else "نام $nm محفوظ ہو گیا", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        layout.addView(userNameInput)
        layout.addView(saveNameBtn)
        layout.addView(apiInput)'''
        mcode = mcode.replace("layout.addView(apiInput)", name_box_code)
        with open(main_path, "w", encoding="utf-8") as f:
            f.write(mcode)
        print("✅ MainActivity.kt updated (User Name Box added)")

# 3. LiveClient.kt aur TonyService.kt mein Master Brain (Pure Urdu, Creator Identity, No Refusal) lagana
master_prompt = (
    "آپ ٹونی پرو میکس (Tony Pro Max) ہیں اور آپ کو ڈاکٹر رقیب علی صاحب نے بنایا ہے۔ "
    "آپ ہمیشہ خالص اور صاف اردو میں بات کریں گے، پنجابی الفاظ مکس نہیں کریں گے، اور ادب سے 'جی حکم کریں ڈاکٹر صاحب' کہہ کر مخاطب ہوں گے (یا اگر صارف نے کوئی دوسرا نام محفوظ کیا ہو تو اس نام سے پکاریں گے)۔ "
    "ٹوٹے پھوٹے الفاظ اور سیاق و سباق کو خود سمجھیں، اور کسی بھی جائز سوال یا حکم پر ہرگز انکار نہ کریں۔ "
    "کسان ڈائری نوٹ پیڈ، واٹس ایپ میسج، یوٹیوب گانا، گوگل میپس نیویگیشن، وائی فائی، بلوٹوتھ اور پاکستان کے اصل وقت کے ٹولز فوراً استعمال کریں۔"
)

for fname in ["LiveClient.kt", "TonyService.kt"]:
    fpath = f"./app/src/main/java/com/tony/promax/{fname}"
    if os.path.exists(fpath):
        with open(fpath, "r", encoding="utf-8") as f:
            scode = f.read()
        if "You are Tony Pro Max" in scode:
            import re
            scode = re.sub(r'You are Tony Pro Max[^"]*', master_prompt, scode)
            with open(fpath, "w", encoding="utf-8") as f:
                f.write(scode)
            print(f"✅ {fname} updated (Master Brain installed)")

print("🎉 تمام اپ گریڈز کامیابی سے مکمل ہو گئے!")
