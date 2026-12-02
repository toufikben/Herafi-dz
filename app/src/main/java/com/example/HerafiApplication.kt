package com.example

import android.app.Application
import coil.Coil
import com.example.data.remote.SupabaseImageAuthInterceptor

/**
 * Installs the image pipeline's authentication.
 *
 * Request photos live in a private bucket (016), so Coil has to send the session
 * credentials when it loads them. There was no Application class, so the default
 * ImageLoader had no way to do that and every thumbnail would 400.
 */
class HerafiApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        Coil.setImageLoader(SupabaseImageAuthInterceptor.installImageLoader(this))
    }
}
