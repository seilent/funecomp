package net.seilent.funecomp.ui

internal const val RECEIVER = "receiver mode"

private object ReceiverSheet

internal fun receiverSheet(ctx: Ctx, keep: Keep) {
    if (ctx.control.receiverAsked) return
    val d = ctx.live()
    val hello = d.hello ?: return
    onOffSheet(ctx, RECEIVER, d.receiving, keep, ReceiverSheet) { on ->
        val now = ctx.live()
        if (!ctx.control.receiverAsked && now.hello === hello && now.receiving != on) {
            ctx.control.receiverMode(on) { word -> if (word != null) ctx.toast.show(RECEIVER, word) }
        }
    }
}

internal fun receiverEnd(ctx: Ctx) = ctx.sheet.closeIf(ReceiverSheet)
