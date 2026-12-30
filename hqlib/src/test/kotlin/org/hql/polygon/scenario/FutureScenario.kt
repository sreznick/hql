package org.hql.polygon.scenario

import org.hql.polygon.fixtures.FutureFixture
import java.lang.ref.Reference

internal class FutureScenario : PolygonScenario {
    override val scenarioName = "futures_all_phases"
    private var fixture: FutureFixture? = null

    override fun setupSync() {
        fixture = FutureFixture()
    }

    override fun close() {
        Reference.reachabilityFence(fixture)
        fixture = null
    }
}
