package com.example.smartdoor

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight

@Composable
fun MonitorScreen(state: SmartDoorState, settings: DoorSettings, onBack: () -> Unit) {
    DoorPage {
        TextButton(onClick = onBack) { Text("← 관리자") }
        DoorPageTitle("실시간 모니터", "기기에서 도착한 값을 바로 확인해요")

        DoorCard {
            DoorLabel("BLE · 접근 신호")
            DoorInfoRow("연결", state.connectionText)
            DoorInfoRow("재연결", state.reconnectStatus)
            DoorInfoRow("현재 RSSI", state.rssi?.let { "$it dBm" } ?: "데이터 없음")
            DoorInfoRow("최근 평균", state.averageRssi?.let { "$it dBm" } ?: "데이터 없음")
            DoorInfoRow("자동 열림 기준", "${settings.threshold} dBm")
            DoorInfoRow("신호 모드", if (settings.virtualSignal) "가상" else "실제")
            DoorMutedText("최근 기록: ${state.rssiHistory.takeLast(12).joinToString(", ").ifEmpty { "데이터 없음" }}")
        }

        DoorCard {
            DoorLabel("서보")
            DoorInfoRow("현재 각도", state.currentAngle?.let { "$it°" } ?: "데이터 없음")
            DoorInfoRow("목표 각도", state.targetAngle?.let { "$it°" } ?: "데이터 없음")
            DoorInfoRow("동작", if (state.moving) "이동 중" else "대기 중")
        }

        DoorCard {
            DoorLabel("문 앞 감지 센서")
            DoorInfoRow("거리", state.distanceCm?.let { "%.1f cm".format(it) } ?: "데이터 없음")
            DoorInfoRow("측정 상태", state.ultrasonicStatus)
            DoorInfoRow("측정 주기", "${settings.ultrasonicPeriodMs} ms")
        }

        DoorCard {
            DoorLabel("물리 버튼")
            DoorInfoRow("입력", state.buttonPressed?.let { if (it) "LOW · 눌림" else "HIGH · 해제" } ?: "데이터 없음")
            DoorInfoRow("누른 시간", "${state.buttonHoldMs} ms")
            DoorInfoRow("클릭 수", "${state.buttonCount}회")
            DoorInfoRow("최근 이벤트", state.buttonEvent)
            DoorInfoRow("등록 모드", if (state.registrationMode) "진행 중" else "꺼짐")
        }

        DoorCard {
            DoorLabel("출력 · 시스템")
            DoorInfoRow("LED", state.ledOn?.let { if (it) "ON · ${state.ledPattern}" else "OFF" } ?: "데이터 없음")
            DoorInfoRow("부저", state.buzzerOn?.let { if (it) "ON" else "OFF" } ?: "데이터 없음")
            DoorInfoRow("최근 beep", "${state.lastBeepMs} ms")
            DoorInfoRow("ESP32 uptime", state.uptimeSeconds?.let { "$it 초" } ?: "데이터 없음")
            DoorInfoRow("마지막 명령", state.lastCommand)
            DoorInfoRow("마지막 오류", state.lastError)
            DoorInfoRow("배터리", "측정 기능 없음")
        }
    }
}
