# 빌드와 검증 기록

2026년 12월 보관 소스에서 앱과 펌웨어를 다시 빌드했다. 설치 파일, 서명 키, 개인 PC 경로와 빌드 캐시는 배포하지 않는다.

## Android

[SmartDoor](../android/SmartDoor)와 [EmergencyDoor](../android/EmergencyDoor)는 별도 Gradle 프로젝트다. JDK 17 호환 설정, Android SDK 37과 로컬 Gradle 9.6.0을 사용한다. 각 폴더에서 설치된 Gradle로 다음 작업을 실행한다.

```sh
gradle testDebugUnitTest assembleDebug
```

두 앱 모두 디버그 빌드를 완료했다. [일반 앱 단위 테스트](../android/SmartDoor/app/src/test/java/com/example/smartdoor/SafetyDetectorTest.kt) 6개가 모두 통과했다. 긴급 앱의 별도 단위 테스트 결과는 없다.

| 안전 확인 시험 | 검증 대상 |
|---|---|
| 갑작스러운 신호 소실과 거리 급변 | 대기 시간 및 응답 처리 |
| 점진적 이탈과 단일 근접 표본 | 불필요한 확인 요청 억제 |
| 다시 가까워짐과 도움 요청 | 확인 취소 또는 즉시 요청 전환 |

## ESP32

[SmartDoorESP32](../esp32/SmartDoorESP32) 스케치는 Arduino ESP32 코어 3.3.12와 ESP32Servo를 사용했다. BLE 명령 수신과 상태 알림을 분리하고 Preferences에 설정을 보관한다.

```sh
arduino-cli compile --fqbn esp32:esp32:esp32 esp32/SmartDoorESP32
```

저장소 최상위에서 컴파일한 결과 프로그램 공간 86%, 전역 변수용 동적 메모리 13%를 사용했다. 메모리 수치는 빌드 시점의 값이다.

## 현장 시험 기록

초기 설계는 9월 17일 구상도, 제작 과정은 12월 결과보고서와 발표자료, 입실은 외부 개방 시연 영상을 기준으로 정리했다. 다시 수행한 빌드 및 단위 테스트에는 실제 문, 배터리와 스마트폰을 사용한 하드웨어 재시험이 포함되지 않는다.
