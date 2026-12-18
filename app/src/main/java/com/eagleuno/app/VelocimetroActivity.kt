package com.eagleuno.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

class VelocimetroActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Mantém a tela sempre ligada enquanto dirige
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            SpeedRacerTelemetryApp(onBackClick = { finish() })
        }
    }
}

@Composable
fun SpeedRacerTelemetryApp(onBackClick: () -> Unit) {
    val context = LocalContext.current

    // Estados da Telemetria
    var velocidadeKmh by remember { mutableIntStateOf(0) }
    var distanciaMetros by remember { mutableDoubleStateOf(0.0) }
    var tempoDecorridoSegundos by remember { mutableLongStateOf(0L) }
    var direcaoBussola by remember { mutableStateOf("N") }
    var resetTrigger by remember { mutableIntStateOf(0) }
    var showDonateDialog by remember { mutableStateOf(false) }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        hasPermission = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    // Cronômetro da viagem
    LaunchedEffect(resetTrigger) {
        tempoDecorridoSegundos = 0L
        val startTime = SystemClock.elapsedRealtime()
        while (true) {
            delay(1000L)
            tempoDecorridoSegundos = (SystemClock.elapsedRealtime() - startTime) / 1000L
        }
    }

    // Listener de GPS de Alta Precisão (100ms)
    DisposableEffect(hasPermission, resetTrigger) {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var lastLocation: Location? = null

        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val speed = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt() else 0
                // Filtra ruído parado (< 2 km/h zera)
                velocidadeKmh = if (speed < 2) 0 else speed

                lastLocation?.let { prev ->
                    val delta = prev.distanceTo(location)
                    if (delta > 1.5f && velocidadeKmh > 0) {
                        distanciaMetros += delta
                    }
                }
                lastLocation = location

                CoverScreenWidgetProvider.updateAllCoverWidgets(
                    context,
                    velocidadeKmh.toFloat(),
                    distanciaMetros / 1000.0,
                    tempoDecorridoSegundos * 1000L
                )
                NormalWidgetProvider.updateAllWidgets(
                    context,
                    velocidadeKmh.toFloat(),
                    distanciaMetros / 1000.0,
                    tempoDecorridoSegundos * 1000L
                )
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }

        if (hasPermission) {
            try {
                @SuppressLint("MissingPermission")
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    100L, // Resposta ultra-rápida 100ms
                    0f,
                    locationListener
                )
            } catch (_: Exception) {
            }
        }

        onDispose {
            locationManager.removeUpdates(locationListener)
        }
    }

    // Sensor da Bússola
    DisposableEffect(Unit) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        val sensorListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                    val rotationMatrix = FloatArray(9)
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    val orientation = FloatArray(3)
                    SensorManager.getOrientation(rotationMatrix, orientation)
                    var azimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
                    if (azimuth < 0) azimuth += 360f
                    direcaoBussola = getCardinalDirection(azimuth)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        rotationSensor?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }

        onDispose {
            sensorManager.unregisterListener(sensorListener)
        }
    }

    val distanciaFormatada = String.format(Locale("pt", "BR"), "%.2f", distanciaMetros / 1000.0)
    val horas = tempoDecorridoSegundos / 3600
    val minutos = (tempoDecorridoSegundos % 3600) / 60
    val segundos = tempoDecorridoSegundos % 60
    val tempoFormatado = String.format(Locale.US, "%02d:%02d:%02d", horas, minutos, segundos)

    SpeedRacerHudScreen(
        velocidadeKmh = velocidadeKmh,
        distanciaKm = distanciaFormatada,
        tempoViagem = tempoFormatado,
        direcaoBussola = direcaoBussola,
        onBackClick = onBackClick,
        onDonateClick = { showDonateDialog = true },
        onResetClick = {
            distanciaMetros = 0.0
            velocidadeKmh = 0
            resetTrigger++
        }
    )

    if (showDonateDialog) {
        DonateDialog(onDismiss = { showDonateDialog = false })
    }
}

@Composable
fun SpeedRacerHudScreen(
    velocidadeKmh: Int,
    distanciaKm: String,
    tempoViagem: String,
    direcaoBussola: String,
    onBackClick: () -> Unit,
    onDonateClick: () -> Unit,
    onResetClick: () -> Unit
) {
    // Animação contínua do arco-íris RGB nas bordas
    val infiniteTransition = rememberInfiniteTransition(label = "rgb_loop")
    val rgbAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rgb_angle"
    )

    // Pulso de brilho RGB intenso no número da velocidade
    val glowPulse by infiniteTransition.animateFloat(
        initialValue = 24f,
        targetValue = 54f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_pulse"
    )

    // Vibração do emblema Mach 5 quando o carro está andando
    val machVibration by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = if (velocidadeKmh > 0) -5f else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 75, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "mach_vibration"
    )

    val rgbSpectrum = listOf(
        Color(0xFF00FFFF), // Ciano
        Color(0xFF00FF66), // Verde Neon
        Color(0xFFFFFF00), // Amarelo
        Color(0xFFFF0044), // Vermelho Speed Racer
        Color(0xFFFF00FF), // Magenta
        Color(0xFF00FFFF)
    )

    // Fundo 100% Preto Puro Dark AMOLED (#000000) com borda RGB rotativa
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF000000))
            .drawBehind {
                rotate(degrees = rgbAngle) {
                    drawRect(
                        brush = Brush.sweepGradient(rgbSpectrum),
                        style = Stroke(width = 12.dp.toPx())
                    )
                }
            }
            .padding(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. TOPO: Voltar | Bússola | Botão Doação ☕ | Reset
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Botão Voltar
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .border(1.5.dp, Color(0xFFFF0055), CircleShape)
                        .clickable { onBackClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "<", color = Color(0xFFFF0055), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }

                // Bússola + Bandeira Quadriculada
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "[ 🧭 $direcaoBussola ]",
                        color = Color(0xFF00FFFF),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    CheckeredFlagIcon()
                }

                // Botão de Doação ☕ / Apoiar
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF1E1400))
                        .border(1.5.dp, Color(0xFFFFD700), RoundedCornerShape(20.dp))
                        .clickable { onDonateClick() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "☕ DOAR",
                        color = Color(0xFFFFD700),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                // Botão Reset
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .border(1.5.dp, Color(0xFF00FFCC), CircleShape)
                        .clickable { onResetClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "↻", color = Color(0xFF00FFCC), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 2. CENTRO: Número da Velocidade GIGANTE + Telemetria + Emblema Mach 5
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                // Esquerda: NÚMERO DA VELOCIDADE GIGANTE (150sp) com Aerofólio Chibi e Glow RGB
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ChibiSpoilerBadge()
                    Text(
                        text = "$velocidadeKmh",
                        style = TextStyle(
                            fontSize = 148.sp,
                            fontWeight = FontWeight.Black,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF00FFFF),
                                    Color(0xFFFFFFFF),
                                    Color(0xFFFF0066)
                                )
                            ),
                            shadow = Shadow(
                                color = Color(0xFF00FFFF),
                                offset = Offset(0f, 0f),
                                blurRadius = glowPulse
                            )
                        )
                    )
                    Text(
                        text = "km/h",
                        color = Color(0xFF00FFCC),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                // Divisor Vertical Faixa Speed Racer
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    repeat(8) { index ->
                        Box(
                            modifier = Modifier
                                .width(5.dp)
                                .height(12.dp)
                                .background(
                                    if (index % 2 == 0) Color(0xFFFF0044) else Color(0xFF00FFFF),
                                    RoundedCornerShape(2.dp)
                                )
                        )
                    }
                }

                // Direita: Telemetria (Distância, Tempo e Emblema Mach 5)
                Column(horizontalAlignment = Alignment.Start) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "🛣️ ", fontSize = 16.sp)
                        Text(
                            text = "$distanciaKm km",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "⏱️ ", fontSize = 16.sp)
                        Text(
                            text = tempoViagem,
                            color = Color(0xFF00FFFF),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    // Emblema Chibi Mach 5
                    Box(modifier = Modifier.offset(y = machVibration.dp)) {
                        SpeedRacerMach5Emblem()
                    }
                }
            }

            // 3. BASE: Barra LED Futurista com Blocos Angulados e Efeito Redline
            FuturisticRpmLedBar(velocidadeKmh = velocidadeKmh, totalSegmentos = 16)
        }
    }
}

@Composable
fun DonateDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val pixKey = "lokaovida-eng@eagleuno.app"

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0D0D12),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .border(2.dp, Brush.horizontalGradient(listOf(Color(0xFFFFD700), Color(0xFFFF0066))), RoundedCornerShape(20.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "☕ APOIE O PROJETO",
                    color = Color(0xFFFFD700),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Gostou do Velocímetro Automotivo HUD? Sua doação PIX ajuda a manter o aplicativo gratuito e com atualizações constantes!",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(16.dp))

                // Chave Pix Container
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF181822), RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFF00FFFF), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "CHAVE PIX (E-MAIL)",
                            color = Color(0xFF00FFCC),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = pixKey,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Button(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText("Pix Key", pixKey)
                            clipboard.setPrimaryClip(clip)
                            Toast.makeText(context, "Chave PIX copiada!", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD700)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = "📋 COPIAR PIX", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF222230)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(text = "FECHAR", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun ChibiSpoilerBadge() {
    Canvas(modifier = Modifier.width(110.dp).height(20.dp)) {
        val w = size.width
        val h = size.height
        // Asa do aerofólio neon
        drawLine(
            brush = Brush.horizontalGradient(listOf(Color(0xFFFF0055), Color(0xFF00FFFF))),
            start = Offset(0f, h * 0.3f),
            end = Offset(w, h * 0.3f),
            strokeWidth = 6f,
            cap = StrokeCap.Round
        )
        // Suportes
        drawLine(Color(0xFF00FFFF), Offset(w * 0.25f, h * 0.3f), Offset(w * 0.3f, h), strokeWidth = 4f)
        drawLine(Color(0xFFFF0055), Offset(w * 0.75f, h * 0.3f), Offset(w * 0.7f, h), strokeWidth = 4f)
    }
}

@Composable
fun CheckeredFlagIcon() {
    Canvas(modifier = Modifier.size(22.dp)) {
        val cell = size.width / 4f
        for (row in 0 until 3) {
            for (col in 0 until 4) {
                val isWhite = (row + col) % 2 == 0
                drawRect(
                    color = if (isWhite) Color.White else Color(0xFF00FFFF),
                    topLeft = Offset(col * cell, row * cell),
                    size = Size(cell, cell)
                )
            }
        }
    }
}

@Composable
fun SpeedRacerMach5Emblem() {
    Row(
        modifier = Modifier
            .background(Color(0xFF0D0D0D), RoundedCornerShape(12.dp))
            .border(1.5.dp, Color(0xFFFF0044), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Círculo branco com "M" do Mach 5
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(Color.White, CircleShape)
                .border(1.5.dp, Color(0xFFFF0044), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "M",
                color = Color(0xFFFF0033),
                fontWeight = FontWeight.Black,
                fontSize = 16.sp
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Column {
            Text(
                text = "MACH 5",
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 11.sp
            )
            Text(
                text = "GO! SPEED",
                color = Color(0xFF00FFFF),
                fontWeight = FontWeight.Bold,
                fontSize = 9.sp
            )
        }
    }
}

@Composable
fun FuturisticRpmLedBar(velocidadeKmh: Int, totalSegmentos: Int = 16) {
    val blocosAtivos = ((velocidadeKmh / 160f) * totalSegmentos).toInt().coerceIn(1, totalSegmentos)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until totalSegmentos) {
                val isAtivo = i < blocosAtivos

                // Esquema de Cores Neon por Faixa de RPM
                val (primaryColor, glowColor) = when {
                    i < 5 -> Pair(Color(0xFF00FFCC), Color(0xFF00FF99))   // Mint Cyberpunk
                    i < 10 -> Pair(Color(0xFF0099FF), Color(0xFF00CCFF))  // Azul Elétrico
                    i < 13 -> Pair(Color(0xFFCC00FF), Color(0xFFFF00FF))  // Magenta Neon
                    else -> Pair(Color(0xFFFF0044), Color(0xFFFF3300))    // Vermelho Redline Mach 5
                }

                // Quadrado Futurista Angulado / Paralelogramo
                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    val skew = 5f // Angulação no topo para formato esportivo chamfered

                    val path = Path().apply {
                        moveTo(skew, 0f)
                        lineTo(w, 0f)
                        lineTo(w - skew, h)
                        lineTo(0f, h)
                        close()
                    }

                    if (isAtivo) {
                        // Preenchimento brilhante com gradiente
                        drawPath(
                            path = path,
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.White.copy(alpha = 0.9f), primaryColor, glowColor)
                            )
                        )
                        // Borda neon brilhante
                        drawPath(
                            path = path,
                            color = primaryColor,
                            style = Stroke(width = 3f)
                        )
                    } else {
                        // Inativo: Vidro translúcido escuro com borda sutil
                        drawPath(
                            path = path,
                            color = Color(0xFF121218)
                        )
                        drawPath(
                            path = path,
                            color = primaryColor.copy(alpha = 0.25f),
                            style = Stroke(width = 1.5f)
                        )
                    }
                }
            }
        }

        // Rótulos Infinitos RPM
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "🏁 0 KM/H",
                color = Color(0xFF00FFCC),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = if (velocidadeKmh > 120) "🔥 TURBO MAX!" else "⚡ SHIFT LIGHT",
                color = if (velocidadeKmh > 120) Color(0xFFFF0044) else Color(0xFF0099FF),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = "160 KM/H 🚀",
                color = Color(0xFFFF0044),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
        }
    }
}

private fun getCardinalDirection(azimuth: Float): String {
    val directions = arrayOf("N", "NE", "L", "SE", "S", "SO", "O", "NO")
    val index = ((azimuth + 22.5f) / 45.0f).toInt() % 8
    return directions[index]
}
