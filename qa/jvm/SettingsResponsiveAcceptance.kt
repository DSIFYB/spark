package dev.lumen.chat

/** Exact breakpoint checks against compiled app, not real native view measurement. */
fun main() {
    val narrow = SettingsLayout.width(320,1f)
    val available = narrow-32
    check(narrow in 1..320&&available>0)
    val gap=10
    check(!SettingsLayout.stackFooter(available,70,88,gap))
    check(SettingsLayout.stackFooter(available,110,156,gap))
    check(SettingsLayout.stackFooter(199,55,95,gap))
    check(!SettingsLayout.stackFooter(200,55,95,gap))
    check(!SettingsLayout.stackFooter(200,95,55,gap))
    check(SettingsLayout.heightCap(640) in 490..510)
    println("PASS settings footer: narrow/large labels stack while ordinary labels remain aligned, exact breakpoint and body cap")
}
