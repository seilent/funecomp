package net.seilent.funecomp

import org.robolectric.android.controller.ActivityController
import org.robolectric.android.controller.ServiceController

internal class Built {
    private val mains = ArrayList<ActivityController<Main>>()
    private val services = ArrayList<ServiceController<LinkService>>()

    fun main(c: ActivityController<Main>): ActivityController<Main> = c.also { mains += it }

    fun service(c: ServiceController<LinkService>): ServiceController<LinkService> = c.also { services += it }

    fun destroy(c: ServiceController<LinkService>) {
        services -= c
        c.destroy()
    }

    fun destroy() {
        mains.filter { !it.get().isDestroyed }.forEach { it.pause().stop().destroy() }
        mains.clear()
        services.forEach { it.destroy() }
        services.clear()
    }
}
