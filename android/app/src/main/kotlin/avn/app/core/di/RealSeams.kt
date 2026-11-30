package avn.app.core.di

/**
 * WS03-02: the seams that use their real implementation; every other seam gets its fake. Built from
 * `-Pavn.realSeams=camera,detector,...` (empty = all fakes). Swapping only changes the DI binding,
 * never a caller (android/CLAUDE.md rule 1).
 */
data class RealSeams(val names: Set<String>) {
    operator fun contains(name: String) = name in names

    companion object {
        val ALL_FAKES = RealSeams(emptySet())

        fun parse(csv: String) = RealSeams(csv.split(',').map(String::trim).filter(String::isNotEmpty).toSet())
    }
}
