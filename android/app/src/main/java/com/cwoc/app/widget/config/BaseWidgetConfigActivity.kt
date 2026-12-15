package com.cwoc.app.widget.config

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * Base class for widget configuration activities.
 * Handles common logic: reading appWidgetId from intent, accessing SharedPreferences,
 * saving config, and finishing with the appropriate result.
 *
 * Subclasses should call setContentView() in onCreate() after super.onCreate(),
 * then present their configuration UI.
 */
abstract class BaseWidgetConfigActivity : AppCompatActivity() {

    protected var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
        private set

    protected lateinit var prefs: SharedPreferences
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Standard Android widget config pattern: set CANCELED by default
        // so that if the user backs out, the widget isn't added
        setResult(Activity.RESULT_CANCELED)

        // Read appWidgetId from the intent that launched this activity
        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        // If we didn't get a valid widget ID, finish immediately
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        // Access the shared widget config preferences
        prefs = getSharedPreferences("cwoc_widget_config", Context.MODE_PRIVATE)
    }

    /**
     * Save a configuration value to SharedPreferences.
     */
    protected fun saveConfig(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    /**
     * Finish the config activity with RESULT_OK and the appWidgetId,
     * signaling to the widget host that configuration is complete.
     */
    protected fun finishWithResult() {
        val resultIntent = Intent().apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        setResult(Activity.RESULT_OK, resultIntent)
        requestWidgetUpdate()
        finish()
    }

    /**
     * Ask this widget's provider to redraw now that config is saved. The system's
     * initial onUpdate fires before configuration finishes (no location/settings yet),
     * so without this the widget keeps showing its "unavailable" state.
     */
    private fun requestWidgetUpdate() {
        try {
            val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider
            if (provider == null) {
                android.util.Log.e("WidgetConfig", "requestWidgetUpdate: no provider for widget $appWidgetId")
                return
            }
            val updateIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                component = provider
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(appWidgetId))
            }
            sendBroadcast(updateIntent)
            com.cwoc.app.widget.refresh.WidgetLog.log(
                applicationContext, "WidgetConfig",
                "requested update for widget $appWidgetId via ${provider.className}"
            )
        } catch (e: Exception) {
            android.util.Log.e("WidgetConfig", "requestWidgetUpdate failed for widget $appWidgetId: ${e.message}", e)
        }
    }

    /**
     * Cancel the configuration — sets RESULT_CANCELED and finishes.
     * The widget will not be placed on the home screen.
     */
    protected fun cancelConfig() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }
}
