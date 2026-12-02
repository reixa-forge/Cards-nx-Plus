package dev.reixaforge.cardsnx.pairing

/** The one Switch this phone is paired with: its 32-hex key and the last IP it was seen at (if known). */
data class PairedSwitch(val key: String, val ip: String?)
