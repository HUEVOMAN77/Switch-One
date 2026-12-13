package com.nx.android.domain

/**
 * What a game needs before it is ported: the profile the app ships (the payload's tree).
 *
 * The keys are the profile's own (dm/games/<title ID>/android.tsv): the graphics API the game draws with,
 * whether it plays over the local network, what the device has to have, and how far the profile goes.
 * A game with no profile here is one this app knows nothing about.
 *
 * Lives in domain/ (pure data, no Android): the compatibility checks read it here, and
 * data/library/ProfileReader is only the reader that fills it from disk.
 */
data class GameProfile(
    val status: String = "",      // playable | wip | boots | experimental (the profile's own word)
    val graphics: String = "",    // vulkan | gl | nvn ('' when it is not known)
    val lan: Boolean = false,     // playable over the local network with several devices
    val requires: List<String> = emptyList(),   // device features the game needs (bcn: BC texture compression)
)
