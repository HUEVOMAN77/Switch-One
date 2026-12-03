package com.nx.android.domain.environment

/**
 * What the environment's build is doing right now.
 *
 * The build used to be one thing (unpacking the archive the app carries), so a percentage was
 * enough. With the environment in parts the build has phases the player can tell apart: the
 * download takes minutes on a mobile line, the check is quick, and the unpack is the old
 * seconds-long step. The dialog shows the phase; the onboarding step keeps showing the
 * percentage.
 *
 * Free of Android, so the tests run on the JVM.
 */
enum class EnvPhase(val key: String) {
    /** The parts are on their way from the release */
    DOWNLOAD("download"),

    /** A part that arrived is checked (its size and its SHA-256) */
    VERIFY("verify"),

    /** The parts are unpacked into the environment's folders */
    UNPACK("unpack"),
}
