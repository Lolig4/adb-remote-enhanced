package com.jcapps.adbremote.ntp

/** Process-lifetime cache of the last [SafeTimeInfo]. */
class InMemorySntpCache {
    // obf: C1518 (tag 11; R8-merged class, synthetic ctor C1518(11, false))

    // obf: f6763
    @Volatile
    var timeInfo: SafeTimeInfo? = null
}
