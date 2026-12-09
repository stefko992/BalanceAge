package com.example.myapplication

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.milliseconds

// Състояния на теста
enum class AppState {
    IDLE, COUNTDOWN, RUNNING, FINISHED
}

// Нива на чувствителност на сензорите
enum class Sensitivity(val label: String, val threshold: Float) {
    LOW("Ниска", 4.2f),
    MEDIUM("Средна", 3.0f),
    HIGH("Висока", 2.0f)
}

// Модел за нормативна възрастова група
data class NormativeGroup(
    val range: String,
    val meanSeconds: Double,
    val bestSeconds: Double
)

// Референтни стойности със затворени очи
val NORMS = listOf(
    NormativeGroup("18–39 г.", 9.4, 15.2),
    NormativeGroup("40–49 г.", 7.3, 12.7),
    NormativeGroup("50–59 г.", 4.8, 8.3),
    NormativeGroup("60–69 г.", 2.8, 4.4),
    NormativeGroup("70–79 г.", 2.0, 3.1),
    NormativeGroup("80+ г.", 1.3, 1.9)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    BalanceAgeApp(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

@Composable
fun BalanceAgeApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current

    // Инициализация на сензорите и вибрацията
    val sensorManager = remember {
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }
    val vibrator = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    // Променливи за състоянието и измерването
    var appState by remember { mutableStateOf(AppState.IDLE) }
    var countdown by remember { mutableIntStateOf(3) }
    var elapsedMillis by remember { mutableLongStateOf(0L) }
    var startTime by remember { mutableLongStateOf(0L) }
    var sensitivity by remember { mutableStateOf(Sensitivity.MEDIUM) }
    var stopReason by remember { mutableStateOf("") }
    var currentDeviation by remember { mutableFloatStateOf(0f) }

    // Звуков сигнал и вибрация при броене и край
    fun playSoundAndVibrate(isFinished: Boolean = false) {
        try {
            val toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
            if (isFinished) {
                toneGen.startTone(ToneGenerator.TONE_PROP_BEEP2, 350)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 100, 300), -1))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(500)
                }
            } else {
                toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(100)
                }
            }
        } catch (_: Exception) {
        }
    }

    // Приключване на теста със зададена причина
    fun finishTest(reason: String) {
        if (appState == AppState.RUNNING) {
            stopReason = reason
            appState = AppState.FINISHED
            playSoundAndVibrate(isFinished = true)
        }
    }

    // Слушане на акселерометъра и жироскопа по време на теста
    DisposableEffect(appState, sensitivity) {
        if (appState != AppState.RUNNING) {
            return@DisposableEffect onDispose {}
        }

        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                if (event == null || appState != AppState.RUNNING) return

                // Гратисен период от 1 секунда след старта
                val timeSinceStart = SystemClock.elapsedRealtime() - startTime
                if (timeSinceStart < 1000L) return

                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    val x = event.values[0]
                    val y = event.values[1]
                    val z = event.values[2]
                    val totalG = sqrt(x * x + y * y + z * z)
                    val dev = abs(totalG - SensorManager.GRAVITY_EARTH)
                    currentDeviation = dev

                    if (dev > sensitivity.threshold) {
                        finishTest("Загуба на равновесие (отклонение ${String.format(Locale.US, "%.1f", dev)} м/с²)")
                    }
                } else if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
                    val gx = event.values[0]
                    val gy = event.values[1]
                    val gz = event.values[2]
                    val rot = sqrt(gx * gx + gy * gy + gz * gz)
                    if (rot > 1.8f) {
                        finishTest("Рязко завъртане на тялото")
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        sensorManager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_UI)
        if (gyroscope != null) {
            sensorManager.registerListener(listener, gyroscope, SensorManager.SENSOR_DELAY_UI)
        }

        onDispose {
            sensorManager.unregisterListener(listener)
        }
    }

    // 3-секундно обратно броене преди старта
    LaunchedEffect(appState) {
        if (appState == AppState.COUNTDOWN) {
            countdown = 3
            while (countdown > 0) {
                playSoundAndVibrate(isFinished = false)
                delay(1000L.milliseconds)
                countdown -= 1
            }
            playSoundAndVibrate(isFinished = false)
            startTime = SystemClock.elapsedRealtime()
            elapsedMillis = 0L
            currentDeviation = 0f
            appState = AppState.RUNNING
        }
    }

    // Отчитане на времето с таван от 45 секунди
    LaunchedEffect(appState) {
        if (appState == AppState.RUNNING) {
            while (appState == AppState.RUNNING) {
                val currentElapsed = SystemClock.elapsedRealtime() - startTime
                elapsedMillis = currentElapsed
                if (currentElapsed >= 45000L) {
                    finishTest("Достигнат таван на теста (45.0 сек)")
                    break
                }
                delay(40L.milliseconds)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Заглавен банер
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Balance Age",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "Тест за стоене на един крак",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        when (appState) {
            // Начален екран
            AppState.IDLE -> {
                InstructionsCard()
                Spacer(modifier = Modifier.height(16.dp))

                SensitivitySelector(
                    selected = sensitivity,
                    onSelect = { sensitivity = it }
                )

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = { appState = AppState.COUNTDOWN },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(text = "Започни тест", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(modifier = Modifier.height(20.dp))
                NormativeReferenceTable()
            }

            // Екран за подготовка
            AppState.COUNTDOWN -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp, horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = "Пригответе се!", fontSize = 22.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Поставете телефона до гърдите си и вдигнете единия крак.",
                            textAlign = TextAlign.Center,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(30.dp))
                        Box(
                            modifier = Modifier
                                .size(110.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = countdown.toString(),
                                fontSize = 56.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }

            // Екран по време на измерване
            AppState.RUNNING -> {
                val seconds = elapsedMillis / 1000.0
                val stabilityProgress = (currentDeviation / sensitivity.threshold).coerceIn(0f, 1f)
                val statusColor by animateColorAsState(
                    targetValue = if (stabilityProgress > 0.7f) Color(0xFFCC5451) else MaterialTheme.colorScheme.primary,
                    label = "цвятНаСтатус"
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Дръжте очите затворени!",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Text(
                            text = String.format(Locale.US, "%.1f сек", seconds),
                            fontSize = 56.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = statusColor
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Сензорна активност (отклонение):",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { stabilityProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp)),
                            color = statusColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                OutlinedButton(
                    onClick = { finishTest("Ръчно прекратяване от потребителя") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(text = "Спри теста", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Екран с крайния резултат
            AppState.FINISHED -> {
                val seconds = elapsedMillis / 1000.0
                val (ageEstimate, evaluation) = evaluateResult(seconds)

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Резултат от теста",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = String.format(Locale.US, "%.1f сек", seconds),
                            fontSize = 48.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            Text(
                                text = "Ориентировъчна възраст: $ageEstimate",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = evaluation,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Причина: $stopReason",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Button(
                    onClick = { appState = AppState.IDLE },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(text = "Нов тест", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(modifier = Modifier.height(20.dp))
                NormativeReferenceTable(highlightedGroup = ageEstimate)
            }
        }
    }
}

// Карта с инструкции за потребителя
@Composable
fun InstructionsCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = "Инструкции за провеждане",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            InstructionRow(step = "1", text = "Застанете боси на удобен, равен под.")
            InstructionRow(step = "2", text = "Притиснете телефона вертикално към гърдите си.")
            InstructionRow(step = "3", text = "Натиснете „Започни тест“ и изчакайте отброяването (3 сек).")
            InstructionRow(step = "4", text = "Вдигнете единия крак и затворете очи.")
            InstructionRow(step = "5", text = "Сензорите регистрират залитане и спират таймера със звуков сигнал.")
        }
    }
}

// Отделен ред от инструкциите
@Composable
fun InstructionRow(step: String, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = step,
                color = MaterialTheme.colorScheme.onPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = text,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp
        )
    }
}

// Избор на праг на чувствителност
@Composable
fun SensitivitySelector(
    selected: Sensitivity,
    onSelect: (Sensitivity) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Чувствителност на сензора",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Sensitivity.entries.forEach { item ->
                    FilterChip(
                        selected = selected == item,
                        onClick = { onSelect(item) },
                        label = { Text(item.label) }
                    )
                }
            }
        }
    }
}

// Таблица с нормативни стойности по възраст
@Composable
fun NormativeReferenceTable(highlightedGroup: String? = null) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Нормативни стойности (Спрингър и др.)",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Тест на един крак със затворени очи",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Възраст", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1.2f))
                Text("Средно", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                Text("Най-добро", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

            NORMS.forEach { item ->
                val isSelected = highlightedGroup != null && item.range.contains(highlightedGroup.take(5))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .padding(vertical = 4.dp, horizontal = if (isSelected) 6.dp else 0.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.range,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1.2f)
                    )
                    Text(
                        text = "${item.meanSeconds} сек",
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End
                    )
                    Text(
                        text = "${item.bestSeconds} сек",
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End
                    )
                }
            }
        }
    }
}

// Оценка на възрастта на база измереното време
fun evaluateResult(seconds: Double): Pair<String, String> {
    return when {
        seconds >= 14.0 -> Pair("18–39 г.", "Отличен баланс (над нормата за млади хора)")
        seconds >= 10.0 -> Pair("40–49 г.", "Много добър баланс")
        seconds >= 6.5 -> Pair("50–59 г.", "Добро равновесие")
        seconds >= 3.5 -> Pair("60–69 г.", "Средно ниво на равновесие")
        seconds >= 2.2 -> Pair("70–79 г.", "Под нормата (препоръчват се упражнения)")
        else -> Pair("80+ г.", "Ниско равновесие (повишен риск от залитане)")
    }
}
