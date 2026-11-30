package com.ben.perpetualcalendar.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.ben.perpetualcalendar.ui.CalendarTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// configuration is transactional: cancellation never saves; each widget has independent background alpha.
class WidgetConfigurationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider
        if (provider !in setOf(ComponentName(this, TodayWidget::class.java), ComponentName(this, MonthWidget::class.java))) {
            finish()
            return
        }
        setContent {
            CalendarTheme {
                var transparency by rememberSaveable { mutableFloatStateOf(0f) }
                var loaded by remember { mutableStateOf(false) }
                var saving by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf(false) }
                LaunchedEffect(id) {
                    val opacity = withContext(Dispatchers.IO) { WidgetRenderer.opacity(applicationContext, id) }
                    if (savedInstanceState == null) transparency = (100 - opacity).toFloat()
                    loaded = true
                }
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        Text("小组件透明度", style = MaterialTheme.typography.headlineMedium)
                        Text("背景透明度：${transparency.toInt()}%")
                        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp)).padding(16.dp)) {
                            Column(Modifier.fillMaxWidth().background(
                                // preview the same black background and opaque text as actual widgets.
                                // Previous fill: MaterialTheme.colorScheme.surface.copy(alpha = 1f - transparency / 100f)
                                Color.Black.copy(alpha = 1f - transparency / 100f), RoundedCornerShape(16.dp)).padding(24.dp)) {
                                // Previous text used theme defaults and primary instead of the widget colors.
                                Text("万年历", style = MaterialTheme.typography.titleLarge, color = Color.White)
                                Text("春节 · 休", color = Color(0xFF07C160))
                                Text("仅调整背景，日期和节日保持清晰", color = Color.White)
                            }
                        }
                        Slider(value = transparency, onValueChange = { transparency = it }, valueRange = 0f..100f, enabled = loaded && !saving)
                        Text("0% 为不透明，100% 为完全透明。每个小组件单独设置。")
                        if (error) Text("保存失败，请重试", color = MaterialTheme.colorScheme.error)
                        Button(enabled = loaded && !saving, onClick = {
                            saving = true
                            lifecycleScope.launch {
                                try {
                                    val saved = withContext(Dispatchers.IO) {
                                        check(WidgetRenderer.saveOpacity(applicationContext, id, 100 - transparency.toInt())) { "配置写入失败" }
                                        WidgetRenderer.updateAll(applicationContext)
                                        true
                                    }
                                    if (saved) {
                                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                                        finish()
                                    }
                                } catch (exception: Exception) {
                                    if (exception is kotlinx.coroutines.CancellationException) throw exception
                                    Log.e("WidgetConfiguration", "保存小组件配置失败", exception)
                                    error = true
                                    saving = false
                                }
                            }
                        }) { Text(if (saving) "保存中…" else "保存并添加") }
                        TextButton(enabled = !saving, onClick = { finish() }) { Text("取消") }
                    }
                }
            }
        }
    }
}
