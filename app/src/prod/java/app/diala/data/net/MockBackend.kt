package app.diala.data.net

import android.content.Context

/** The mock backend exists only in the dev flavour. */
object MockBackend {
    fun start(ctx: Context): String = error("The mock backend is only available in the dev build")
}
