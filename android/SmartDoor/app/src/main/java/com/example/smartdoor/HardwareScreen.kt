package com.example.smartdoor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun HardwareScreen(
    state: SmartDoorState,
    settings: DoorSettings,
    onChange: (DoorSettings) -> Unit,
    onCommand: (String) -> Unit,
    onBack: () -> Unit
) {
    DoorPage {
        TextButton(onClick = onBack) { Text("← 관리자") }
        DoorPageTitle("하드웨어", "연결한 부품과 사용 여부를 따로 관리해요")
        DoorMutedText("실제로 배선한 뒤 '설치됨'을 켜주세요. GPIO는 펌웨어에 고정돼 있어요.")

        DeviceCard("서보", "GPIO18", settings.servoInstalled, settings.servoEnabled,
            { onChange(settings.copy(servoInstalled = it, servoEnabled = if (it) settings.servoEnabled else false)) },
            { onChange(settings.copy(servoEnabled = it)) }) {
            Text("현재 ${state.currentAngle?.let { "$it°" } ?: "데이터 없음"} · 목표 ${state.targetAngle?.let { "$it°" } ?: "데이터 없음"}")
            Text("대기 ${settings.restAngle}° · 개방 ${settings.openAngle}° · 1°당 ${settings.servoDelayMs}ms · 유지 ${settings.pressTimeMs}ms")
            Text("마지막 데이터: ${state.lastServoAt}")
            DoorSecondaryButton("개방 테스트", { onCommand("HOLD_OPEN") },
                state.authorized && settings.servoInstalled && settings.servoEnabled)
            DoorSecondaryButton("복귀 테스트", { onCommand("CLOSE") },
                state.authorized && settings.servoInstalled && settings.servoEnabled)
        }

        DeviceCard("문 앞 감지 센서", "TRIG GPIO26 · ECHO GPIO34", settings.ultrasonicInstalled,
            settings.ultrasonicEnabled,
            { onChange(settings.copy(ultrasonicInstalled = it, ultrasonicEnabled = if (it) settings.ultrasonicEnabled else false)) },
            { onChange(settings.copy(ultrasonicEnabled = it)) }) {
            Text("거리: ${if (!settings.ultrasonicEnabled) "사용 안 함" else state.distanceCm?.let { "%.1f cm".format(it) } ?: "데이터 없음"} · ${state.ultrasonicStatus}")
            Text("마지막 측정: ${state.lastSensorAt}")
            IntSlider("측정 주기", settings.ultrasonicPeriodMs, 100..2000, "ms") { onChange(settings.copy(ultrasonicPeriodMs = it)) }
            Text("필터: ${listOf("OFF", "이동평균", "Median")[settings.ultrasonicFilter]}")
            listOf("OFF", "이동평균", "Median").forEachIndexed { index, label ->
                TextButton(onClick = { onChange(settings.copy(ultrasonicFilter = index)) }) { Text(label) }
            }
            DoorSecondaryButton("센서 테스트", { onCommand("TEST_SENSOR") },
                state.authorized && settings.ultrasonicInstalled && settings.ultrasonicEnabled)
        }

        DeviceCard("기기 버튼", "GPIO33 · INPUT_PULLUP", settings.buttonInstalled,
            settings.buttonEnabled,
            { onChange(settings.copy(buttonInstalled = it, buttonEnabled = if (it) settings.buttonEnabled else false)) },
            { onChange(settings.copy(buttonEnabled = it)) }) {
            Text("현재: ${state.buttonPressed?.let { if (it) "눌림" else "해제" } ?: "데이터 없음"}")
            Text("최근 입력: ${state.buttonEvent} · 클릭 ${state.buttonCount}회")
            Text("마지막 데이터: ${state.lastButtonAt}")
            DoorSecondaryButton("버튼 입력 테스트", { onCommand("TEST_BUTTON") },
                state.authorized && settings.buttonInstalled && settings.buttonEnabled)
            Text("1회 상태 확인 · 2회 자가진단 · 3회 자동 열림 전환")
            Text("3초 등록 모드 · 8초 초기화 대기 · 10초 안에 2회 확인")
        }

        DeviceCard("LED", "GPIO27", settings.ledInstalled, settings.ledEnabled,
            { onChange(settings.copy(ledInstalled = it, ledEnabled = if (it) settings.ledEnabled else false)) },
            { onChange(settings.copy(ledEnabled = it)) }) {
            Text("상태: ${state.ledOn?.let { if (it) "ON" else "OFF" } ?: "데이터 없음"} · ${state.ledPattern}")
            Text("마지막 데이터: ${state.lastLedAt}")
            IntSlider("버튼 반응 유지", settings.ledHoldMs, 100..10000, "ms") { onChange(settings.copy(ledHoldMs = it)) }
            DoorSecondaryButton("LED 켜기 테스트", { onCommand("TEST_LED_ON") },
                state.authorized && settings.ledInstalled && settings.ledEnabled)
            DoorSecondaryButton("LED 끄기 테스트", { onCommand("TEST_LED_OFF") },
                state.authorized && settings.ledInstalled && settings.ledEnabled)
            DoorSecondaryButton("3회 점멸 테스트", { onCommand("TEST_LED_BLINK") },
                state.authorized && settings.ledInstalled && settings.ledEnabled)
        }

        DeviceCard("부저", "GPIO25", settings.buzzerInstalled, settings.buzzerEnabled,
            { onChange(settings.copy(buzzerInstalled = it, buzzerEnabled = if (it) settings.buzzerEnabled else false)) },
            { onChange(settings.copy(buzzerEnabled = it)) }) {
            Text("상태: ${state.buzzerOn?.let { if (it) "ON" else "OFF" } ?: "데이터 없음"}")
            Text("최근 beep ${state.lastBeepMs}ms · 마지막 데이터 ${state.lastBuzzerAt}")
            OptionSwitch("조용한 모드", settings.buzzerQuiet,
                { onChange(settings.copy(buzzerQuiet = it)) })
            OptionSwitch("버튼 피드백", settings.buzzerFeedback,
                { onChange(settings.copy(buzzerFeedback = it)) })
            Text("Active buzzer는 소프트웨어로 음량을 조절하지 않습니다.")
            DoorSecondaryButton("짧은 소리 테스트", { onCommand("TEST_BUZZER") },
                state.authorized && settings.buzzerInstalled && settings.buzzerEnabled && !settings.buzzerQuiet)
        }
    }
}

@Composable
private fun DeviceCard(title: String, gpio: String, installed: Boolean, enabled: Boolean,
    onInstalled: (Boolean) -> Unit, onEnabled: (Boolean) -> Unit,
    content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(title == "서보") }
    DoorCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                DoorMutedText(if (installed) "설치됨 · ${if (enabled) "사용 중" else "사용 안 함"}"
                    else "미설치")
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "접기" else "설정")
            }
        }
        if (expanded) {
            DoorPill(gpio, active = false)
            DoorToggleRow("설치됨", checked = installed, onCheckedChange = onInstalled)
            DoorToggleRow("기능 활성화", checked = enabled, onCheckedChange = onEnabled,
                enabled = installed)
            content()
        }
    }
}

@Composable
private fun OptionSwitch(label: String, value: Boolean, onChange: (Boolean) -> Unit,
    enabled: Boolean = true) {
    DoorToggleRow(label, checked = value, onCheckedChange = onChange, enabled = enabled)
}

@Composable
private fun IntSlider(label: String, value: Int, range: IntRange, unit: String,
    onChange: (Int) -> Unit) {
    Column {
        Text("$label: $value $unit")
        Slider(value.coerceIn(range.first, range.last).toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(), colors = doorSliderColors())
    }
}

