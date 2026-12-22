package app.rerun.tv.schedule

import app.rerun.tv.data.ChannelKind
import app.rerun.tv.data.Lineup

/**
 * One-time adjustments applied to a lineup the first time its guide opens after an update.
 * Each runs once per lineup (tracked by [Lineup.setupVersion]), so later changes you make stick.
 */
object LineupSetup {
    const val VERSION = 3

    fun apply(lineup: Lineup): Lineup {
        if (lineup.setupVersion >= VERSION) return lineup
        var l = lineup

        // The holiday channel sits right after the kids' block.
        if (ChannelKind.SEASONAL !in l.kindOrder) {
            val order = l.orderedKinds.filter { it != ChannelKind.SEASONAL }.toMutableList()
            order.add(order.indexOf(ChannelKind.KIDS) + 1, ChannelKind.SEASONAL)
            l = l.copy(kindOrder = order)
        }

        return l.copy(setupVersion = VERSION)
    }
}
