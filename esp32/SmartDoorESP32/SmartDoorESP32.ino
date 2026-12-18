#include <Arduino.h>
#include <ESP32Servo.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <BLESecurity.h>
#include <Preferences.h>
#include <esp_gap_ble_api.h>
#include <esp_gatts_api.h>
#include <freertos/FreeRTOS.h>
#include <freertos/queue.h>

const char* DEVICE_NAME = "SmartDoorESP32";
const char* SERVICE_UUID = "c501e0b4-7dc0-4b24-a08e-34f5a8234001";
const char* COMMAND_UUID = "c501e0b4-7dc0-4b24-a08e-34f5a8234002";
const char* STATUS_UUID = "c501e0b4-7dc0-4b24-a08e-34f5a8234003";

constexpr int SERVO_PIN = 18;
constexpr int BUZZER_PIN = 25, LED_PIN = 27, TRIG_PIN = 26, ECHO_PIN = 34, BUTTON_PIN = 33;
Servo doorServo;
bool servoAttached = false;
Preferences prefs;
BLECharacteristic* statusCharacteristic = nullptr;
BLEServer* bleServer = nullptr;
esp_gatt_if_t serverGattIf = ESP_GATT_IF_NONE;
QueueHandle_t commandQueue = nullptr;

int restAngle = 20;
int openAngle = 90;
int servoDelayMs = 20;
bool reverseServo = false;
bool doorDisabled = false;
bool heldOpen = false;
int pressTimeMs = 1000;
int currentAngle = 20;
int targetAngle = 20;
int currentPulseUs = 711;
int startPulseUs = 711;
int targetPulseUs = 711;
bool servoMoving = false;
unsigned long motionStartedAt = 0;
unsigned long motionDurationMs = 0;
bool targetOpen = false;
bool returnAfterPress = false;
unsigned long lastFrameAt = 0;
unsigned long lastStatusAt = 0;
unsigned long returnAt = 0;
volatile bool phoneConnected = false;
volatile bool restartAdvertising = false;
// Order: servo, ultrasonic, physical button, LED, buzzer.
bool installed[5] = {true, false, true, true, true};
bool enabled[5] = {true, false, true, true, true};
bool quietBuzzer = false, buttonFeedback = true, deviceAutoOpen = false;
bool registrationMode = false, resetConfirm = false;
bool emergencyAlert = false;
unsigned long emergencyNextBeepAt = 0;
int ultrasonicPeriodMs = 200, ultrasonicFilter = 1, ledHoldMs = 2000;
int lastDistance10 = -1, distanceSamples[5] = {}, distanceCount = 0, distanceIndex = 0;
bool ledOutput = false, buzzerOutput = false, rawButton = false, stableButton = false, longHandled = false;
int clickCount = 0, lastBeepMs = 0, blinkTransitions = 0;
int beepPulsesLeft = 0, beepPulseMs = 0, beepGapMs = 0, beepFinalMs = 0;
bool beepGap = false;
unsigned long beepPhaseUntil = 0;
volatile int echoPhase = 0;
volatile unsigned long echoRiseUs = 0, echoPulseUs = 0;
volatile bool echoReady = false;
unsigned long lastSensorAt = 0, echoStartedUs = 0, ledHoldUntil = 0, ledForceOffUntil = 0;
unsigned long blinkChangedAt = 0, buzzerUntil = 0, buttonChangedAt = 0, buttonDownAt = 0;
unsigned long lastReleaseAt = 0, registrationUntil = 0, resetUntil = 0, lastSystemAt = 0;
unsigned long lastButtonReportAt = 0;
struct PeerState {
  bool active = false;
  uint16_t connId = 0;
  esp_bd_addr_t address = {};
  int bondCountAtConnect = 0;
  bool knownAtConnect = false;
  bool denied = false;
  bool registeredHere = false;
  bool authAnnounced = false;
  esp_ble_bond_dev_t* oldBonds = nullptr;
  int oldBondCount = 0;
};
PeerState peers[4];
int connectedPeers = 0;

bool authorizedConnected() {
  for (const PeerState& peer : peers)
    if (peer.active && peer.authAnnounced && !peer.denied) return true;
  return false;
}

PeerState* findPeer(uint16_t connId) {
  for (PeerState& peer : peers) if (peer.active && peer.connId == connId) return &peer;
  return nullptr;
}

void notifyPeer(uint16_t connId, const char* message) {
  if (!bleServer || !statusCharacteristic || serverGattIf == ESP_GATT_IF_NONE) return;
  esp_ble_gatts_send_indicate(serverGattIf, connId,
    statusCharacteristic->getHandle(), strlen(message), (uint8_t*)message, false);
  Serial.println(message);
}

void onGattsEvent(esp_gatts_cb_event_t event, esp_gatt_if_t gattsIf,
                  esp_ble_gatts_cb_param_t*) {
  if (event == ESP_GATTS_REG_EVT || event == ESP_GATTS_CONNECT_EVT)
    serverGattIf = gattsIf;
}

void notifyText(const String& text) {
  if (!statusCharacteristic) return;
  statusCharacteristic->setValue(text.c_str());
  if (phoneConnected) statusCharacteristic->notify();
  Serial.println(text);
}

void sendFlags() {
  String value = "FLAGS:";
  for (int i = 0; i < 5; ++i) value += installed[i] ? '1' : '0';
  value += ':';
  for (int i = 0; i < 5; ++i) value += enabled[i] ? '1' : '0';
  notifyText(value);
}

void sendSnapshot() {
  sendState(); sendFlags();
  notifyText("DIST:" + String(lastDistance10));
  notifyText("BUTTON:" + String(stableButton ? 1 : 0) + ":" + String(clickCount) + ":0");
  notifyText("LED:" + String(ledOutput ? 1 : 0) + ":" + String(blinkTransitions > 0 ? "BLINK" : "BASE"));
  notifyText("BUZZER:" + String(buzzerOutput ? 1 : 0) + ":" + String(lastBeepMs));
  notifyText("MODE:" + String(deviceAutoOpen ? 1 : 0) + ":" + String(registrationMode ? 1 : 0));
  notifyText("DOOR_MODE:" + String(doorDisabled ? 1 : 0) + ":" + String(heldOpen ? 1 : 0));
  notifyText("DIRECTION:" + String(reverseServo ? 1 : 0));
  notifyText("EMERGENCY:" + String(emergencyAlert ? 1 : 0));
  notifyText("UPTIME:" + String(millis() / 1000));
}

void saveFlags() {
  for (int i = 0; i < 5; ++i) {
    char key[8];
    snprintf(key, sizeof(key), "i%d", i); prefs.putBool(key, installed[i]);
    snprintf(key, sizeof(key), "e%d", i); prefs.putBool(key, enabled[i]);
  }
}

struct Command {
  char text[48];
};

void sendState() {
  if (statusCharacteristic == nullptr) return;
  char message[21];
  const char* state = servoMoving ? "MOVING"
                      : targetOpen ? "OPENED" : "CLOSED";
  snprintf(message, sizeof(message), "%s:%d:%d", state, currentAngle, targetAngle);
  statusCharacteristic->setValue(message);
  if (phoneConnected) statusCharacteristic->notify();
  Serial.print("State: ");
  Serial.println(message);
}

int angleToPulse(int angle) {
  return 500 + (angle * 1900L) / 180;
}

void moveServoSmoothly(int newTarget) {
  if (!installed[0] || !enabled[0]) { notifyText("ERROR:SERVO_OFF"); return; }
  if (!servoAttached) {
    doorServo.attach(SERVO_PIN, 500, 2400);
    servoAttached = true;
  }
  targetAngle = constrain(newTarget, 10, 170);
  startPulseUs = currentPulseUs;
  targetPulseUs = angleToPulse(targetAngle);
  servoMoving = startPulseUs != targetPulseUs;
  motionStartedAt = millis();
  motionDurationMs = max(250UL,
    (unsigned long)(abs(targetPulseUs - startPulseUs) * 180.0f / 1900.0f * servoDelayMs));
  returnAt = 0;
  lastFrameAt = motionStartedAt - 20;
  sendState();
}

void setDoorTarget(bool open, bool automaticReturn) {
  if (!installed[0] || !enabled[0]) { notifyText("ERROR:SERVO_OFF"); return; }
  if (open && doorDisabled) { notifyText("ERROR:DOOR_DISABLED"); return; }
  targetOpen = open;
  heldOpen = open && !automaticReturn;
  returnAfterPress = automaticReturn && open;
  moveServoSmoothly(open ? (reverseServo ? restAngle : openAngle)
    : (reverseServo ? openAngle : restAngle));
  notifyText("DOOR_MODE:" + String(doorDisabled ? 1 : 0) + ":" + String(heldOpen ? 1 : 0));
  if (!servoMoving && returnAfterPress) {
    returnAt = millis() + pressTimeMs;
  }
}

class ServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer*, esp_ble_gatts_cb_param_t* param) override {
    PeerState* peer = nullptr;
    for (PeerState& candidate : peers) if (!candidate.active) { peer = &candidate; break; }
    if (!peer) { esp_ble_gap_disconnect(param->connect.remote_bda); return; }
    peer->active = true;
    peer->connId = param->connect.conn_id;
    memcpy(peer->address, param->connect.remote_bda, sizeof(esp_bd_addr_t));
    peer->bondCountAtConnect = esp_ble_get_bond_device_num();
    peer->oldBonds = peer->bondCountAtConnect > 0 ?
      new esp_ble_bond_dev_t[peer->bondCountAtConnect] : nullptr;
    peer->oldBondCount = peer->bondCountAtConnect;
    if (peer->oldBonds &&
        esp_ble_get_bond_device_list(&peer->oldBondCount, peer->oldBonds) != ESP_OK)
      peer->oldBondCount = 0;
    peer->knownAtConnect = false;
    for (int i = 0; i < peer->oldBondCount; ++i)
      if (memcmp(peer->address, peer->oldBonds[i].bd_addr, sizeof(esp_bd_addr_t)) == 0)
        peer->knownAtConnect = true;
    peer->denied = false;
    peer->registeredHere = false;
    peer->authAnnounced = false;
    connectedPeers++;
    phoneConnected = true;
    restartAdvertising = true;
    Serial.printf("Phone connected (%d)\n", connectedPeers);
  }
  void onDisconnect(BLEServer*, esp_ble_gatts_cb_param_t* param) override {
    PeerState* peer = findPeer(param->disconnect.conn_id);
    if (peer) {
      delete[] peer->oldBonds;
      peer->oldBonds = nullptr;
      peer->active = false;
      connectedPeers--;
    }
    phoneConnected = connectedPeers > 0;
    restartAdvertising = true;
    Serial.printf("Phone disconnected (%d)\n", connectedPeers);
  }
};

class CommandCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* characteristic, esp_ble_gatts_cb_param_t* param) override {
    PeerState* peer = findPeer(param->write.conn_id);
    if (!peer) return;
    // Every new bonded phone must write while the physical registration window is open.
    int currentBonds = esp_ble_get_bond_device_num();
    if (registrationMode) {
      peer->registeredHere = true;
      peer->denied = false;
    }
    if (peer->denied ||
        (peer->bondCountAtConnect == 0 && !registrationMode && !peer->registeredHere) ||
        (!peer->knownAtConnect && currentBonds > peer->bondCountAtConnect &&
         !registrationMode && !peer->registeredHere)) {
      peer->denied = true;
      if (currentBonds > 0) {
        esp_ble_bond_dev_t* list = new esp_ble_bond_dev_t[currentBonds];
        int found = currentBonds;
        if (esp_ble_get_bond_device_list(&found, list) == ESP_OK) {
          for (int i = 0; i < found; ++i) {
            bool existed = false;
            for (int j = 0; j < peer->oldBondCount; ++j)
              if (memcmp(list[i].bd_addr, peer->oldBonds[j].bd_addr, sizeof(esp_bd_addr_t)) == 0)
                existed = true;
            if (!existed && memcmp(list[i].bd_addr, peer->address, sizeof(esp_bd_addr_t)) == 0)
              esp_ble_remove_bond_device(list[i].bd_addr);
          }
        }
        delete[] list;
      }
      notifyPeer(peer->connId, "ERROR:REGISTER_FIRST");
      esp_ble_gap_disconnect(peer->address);
      return;
    }
    String text = characteristic->getValue();
    text.trim();
    if (!peer->authAnnounced || text == "STATUS") {
      peer->authAnnounced = true;
      notifyPeer(peer->connId, "AUTH:OK");
    }
    Serial.print("Received: ");
    Serial.println(text);
    if (text.length() == 0 || text.length() >= sizeof(Command::text)) return;
    Command item = {};
    text.toCharArray(item.text, sizeof(item.text));
    if (xQueueSend(commandQueue, &item, 0) != pdTRUE) {
      Serial.println("Command queue full");
    }
  }
};

bool parseSetting(const String& command, const char* prefix, int& value) {
  if (!command.startsWith(prefix)) return false;
  const String number = command.substring(strlen(prefix));
  if (number.length() == 0) return false;
  for (size_t i = 0; i < number.length(); ++i) {
    if (!isDigit(number[i])) return false;
  }
  value = number.toInt();
  return true;
}

void beep(int durationMs = 30, bool force = false) {
  if (!force && (!installed[4] || !enabled[4] || quietBuzzer)) return;
  lastBeepMs = constrain(durationMs, 10, 1000);
  buzzerUntil = millis() + lastBeepMs;
  buzzerOutput = true;
  digitalWrite(BUZZER_PIN, HIGH);
  notifyText("BUZZER:1:" + String(lastBeepMs));
}

void beepSequence(int pulses, int pulseMs, int gapMs, int finalMs = 0) {
  beepPulsesLeft = pulses;
  beepPulseMs = pulseMs;
  beepGapMs = gapMs;
  beepFinalMs = finalMs;
  beepGap = false;
  beepPhaseUntil = 0;
}

void startBlink() {
  if (!installed[3] || !enabled[3]) return;
  blinkTransitions = 6; blinkChangedAt = 0;
}

void runSelfTest() {
  notifyText("EVENT:SELFTEST");
  notifyText("TEST:S" + String(installed[0] && enabled[0] ? 1 : 0) +
    "U" + String(installed[1] && enabled[1] && lastDistance10 >= 0 ? 1 : 0) +
    "B" + String(installed[2] && enabled[2] ? 1 : 0) +
    "L" + String(installed[3] && enabled[3] ? 1 : 0) +
    "Z" + String(installed[4] && enabled[4] ? 1 : 0));
  startBlink();
}

void onButtonClicks(int count) {
  if (resetConfirm) {
    resetConfirm = false;
    if (count == 2) {
      notifyText("EVENT:RESET");
      int bonds = esp_ble_get_bond_device_num();
      if (bonds > 0) {
        esp_ble_bond_dev_t* list = new esp_ble_bond_dev_t[bonds];
        int found = bonds;
        if (esp_ble_get_bond_device_list(&found, list) == ESP_OK) {
          for (int i = 0; i < found; ++i) esp_ble_remove_bond_device(list[i].bd_addr);
        }
        delete[] list;
      }
      prefs.clear();
      delay(30); ESP.restart();
    } else notifyText("EVENT:RESET_CANCEL");
    return;
  }
  if (count == 1) {
    notifyText("EVENT:CONNECTION_CHECK");
    ledHoldUntil = 0;
    blinkTransitions = 6; blinkChangedAt = 0;
    sendSnapshot();
  }
  else if (count == 2) {
    doorDisabled = true; heldOpen = false;
    prefs.putBool("disabled", true);
    setDoorTarget(false, false);
    notifyText("EVENT:OPEN_DISABLED");
    notifyText("DOOR_MODE:1:0");
    beepSequence(2, 85, 110);
  }
  else if (count == 3) {
    doorDisabled = false;
    prefs.putBool("disabled", false);
    setDoorTarget(true, false);
    notifyText("EVENT:HELD_OPEN");
    notifyText("DOOR_MODE:0:1");
    beepSequence(3, 75, 100);
  } else notifyText("EVENT:MULTI");
  startBlink();
}

void processButton(unsigned long now) {
  bool raw = digitalRead(BUTTON_PIN) == LOW;
  if (raw != rawButton) { rawButton = raw; buttonChangedAt = now; }
  if (raw != stableButton && now - buttonChangedAt >= 30) {
    stableButton = raw;
    if (stableButton) {
      bool silencedEmergency = emergencyAlert;
      if (emergencyAlert) {
        emergencyAlert = false;
        beepPulsesLeft = 0; beepFinalMs = 0;
        buzzerOutput = false; digitalWrite(BUZZER_PIN, LOW);
        notifyText("EMERGENCY:0");
        notifyText("EVENT:EMERGENCY_SILENCED");
      }
      buttonDownAt = now; longHandled = silencedEmergency;
      if (!silencedEmergency && buttonFeedback && installed[4] && enabled[4]) beep(25);
      if (!authorizedConnected()) ledHoldUntil = now + ledHoldMs;
    } else if (!longHandled && now - buttonDownAt < 3000) {
      clickCount++; lastReleaseAt = now;
    }
    notifyText("BUTTON:" + String(stableButton ? 1 : 0) + ":" + String(clickCount) + ":0");
  }
  if (stableButton && now - lastButtonReportAt >= 250) {
    lastButtonReportAt = now;
    notifyText("BUTTON:1:" + String(clickCount) + ":" + String(now - buttonDownAt));
  }
  if (stableButton && !longHandled) {
    unsigned long held = now - buttonDownAt;
    if (held >= 8000) {
      longHandled = true; clickCount = 0;
      registrationMode = false;
      resetConfirm = true; resetUntil = now + 10000;
      notifyText("EVENT:RESET_WAIT"); startBlink(); beep(40);
    } else if (held >= 3000 && !registrationMode) {
      registrationMode = true; registrationUntil = now + 60000;
      notifyText("EVENT:REGISTER");
      notifyText("MODE:" + String(deviceAutoOpen ? 1 : 0) + ":1");
      beepSequence(1, 100, 150, 600);
    }
  }
  if (!stableButton && clickCount > 0 && now - lastReleaseAt >= 450) {
    int count = clickCount; clickCount = 0; onButtonClicks(count);
  }
  if (registrationMode && (int32_t)(now - registrationUntil) >= 0) {
    registrationMode = false;
    notifyText("MODE:" + String(deviceAutoOpen ? 1 : 0) + ":0");
  }
  if (resetConfirm && (int32_t)(now - resetUntil) >= 0) {
    resetConfirm = false; notifyText("EVENT:RESET_CANCEL");
  }
}

void processLed(unsigned long now) {
  bool next = authorizedConnected() || (int32_t)(ledHoldUntil - now) > 0;
  if (registrationMode) next = ((now / 250) % 2) == 0;
  if (emergencyAlert) next = ((now / 180) % 2) == 0;
  if (!registrationMode && !emergencyAlert && (int32_t)(ledForceOffUntil - now) > 0) next = false;
  if (!registrationMode && !emergencyAlert && blinkTransitions > 0 && (blinkChangedAt == 0 || now - blinkChangedAt >= 120)) {
    blinkChangedAt = now; blinkTransitions--;
    next = (blinkTransitions % 2) == 1;
  } else if (!registrationMode && !emergencyAlert && blinkTransitions > 0) next = ledOutput;
  if (!registrationMode && !emergencyAlert && (!installed[3] || !enabled[3])) next = false;
  if (next != ledOutput) {
    ledOutput = next; digitalWrite(LED_PIN, next ? HIGH : LOW);
    notifyText("LED:" + String(next ? 1 : 0) + ":" + String(blinkTransitions > 0 ? "BLINK" : "BASE"));
  }
}

void IRAM_ATTR onEchoChange() {
  if (echoPhase == 1 && digitalRead(ECHO_PIN) == HIGH) {
    echoRiseUs = micros(); echoPhase = 2;
  } else if (echoPhase == 2 && digitalRead(ECHO_PIN) == LOW) {
    echoPulseUs = micros() - echoRiseUs;
    echoReady = true; echoPhase = 0;
  }
}

void processUltrasonic(unsigned long now) {
  if (!installed[1] || !enabled[1]) { echoPhase = 0; echoReady = false; return; }
  unsigned long nowUs = micros();
  if (echoPhase == 0 && now - lastSensorAt >= (unsigned long)ultrasonicPeriodMs) {
    lastSensorAt = now;
    digitalWrite(TRIG_PIN, LOW); delayMicroseconds(2);
    digitalWrite(TRIG_PIN, HIGH); delayMicroseconds(10); digitalWrite(TRIG_PIN, LOW);
    echoStartedUs = nowUs; echoPhase = 1;
  }
  if (echoReady) {
    noInterrupts();
    unsigned long duration = echoPulseUs;
    echoReady = false;
    interrupts();
    int measured = (int)(duration * 0.1715f); // centimetres x 10
    if (measured < 20 || measured > 4000) {
      lastDistance10 = -1; notifyText("DIST:INVALID"); return;
    }
    distanceSamples[distanceIndex] = measured;
    distanceIndex = (distanceIndex + 1) % 5;
    if (distanceCount < 5) distanceCount++;
    if (ultrasonicFilter == 0) lastDistance10 = measured;
    else if (ultrasonicFilter == 1) {
      int sum = 0; for (int i = 0; i < distanceCount; ++i) sum += distanceSamples[i];
      lastDistance10 = sum / distanceCount;
    } else {
      int sorted[5]; for (int i = 0; i < distanceCount; ++i) sorted[i] = distanceSamples[i];
      for (int i = 0; i < distanceCount; ++i) for (int j = i + 1; j < distanceCount; ++j)
        if (sorted[j] < sorted[i]) { int t = sorted[i]; sorted[i] = sorted[j]; sorted[j] = t; }
      lastDistance10 = sorted[distanceCount / 2];
    }
    notifyText("DIST:" + String(lastDistance10));
  }
  if (echoPhase && nowUs - echoStartedUs >= 30000) {
    echoPhase = 0; lastDistance10 = -1; notifyText("DIST:INVALID");
  }
}

void processCommand(const String& command) {
  int value = 0;
  if (command == "STATUS") {
    sendSnapshot();
  } else if (command == "OPEN") {
    setDoorTarget(true, true);
  } else if (command == "HOLD_OPEN") {
    setDoorTarget(true, false);
  } else if (command == "CLOSE") {
    setDoorTarget(false, false);
  } else if (command == "TOGGLE") {
    setDoorTarget(!targetOpen, false);
  } else if (command == "EMERGENCY_OPEN") {
    beepPulsesLeft = 0; beepFinalMs = 0;
    bool previouslyDisabled = doorDisabled;
    doorDisabled = false;
    setDoorTarget(true, false);
    doorDisabled = previouslyDisabled;
    emergencyAlert = true;
    emergencyNextBeepAt = 0;
    notifyText("EMERGENCY:1");
    notifyText("EVENT:EMERGENCY_OPEN");
    notifyText("DOOR_MODE:" + String(doorDisabled ? 1 : 0) + ":1");
  } else if (parseSetting(command, "SET_DIRECTION:", value) && value <= 1) {
    reverseServo = value == 1;
    prefs.putBool("reverse", reverseServo);
    notifyText("DIRECTION:" + String(value));
    moveServoSmoothly(targetOpen ? (reverseServo ? restAngle : openAngle)
      : (reverseServo ? openAngle : restAngle));
  } else if (command == "SELFTEST") {
    runSelfTest();
  } else if (command == "TEST_LED_ON") {
    ledHoldUntil = millis() + 3000;
  } else if (command == "TEST_LED_OFF") {
    ledHoldUntil = 0; blinkTransitions = 0; ledForceOffUntil = millis() + 3000;
  } else if (command == "TEST_LED_BLINK") {
    startBlink();
  } else if (command == "TEST_BUZZER") {
    beep(30);
  } else if (command == "TEST_SENSOR") {
    lastSensorAt = millis() - ultrasonicPeriodMs;
  } else if (command == "TEST_BUTTON") {
    notifyText("BUTTON:" + String(stableButton ? 1 : 0) + ":" + String(clickCount) + ":" +
      String(stableButton ? millis() - buttonDownAt : 0));
  } else if (command.startsWith("INSTALL:") || command.startsWith("ENABLE:")) {
    bool install = command.startsWith("INSTALL:");
    int first = command.indexOf(':');
    int second = command.indexOf(':', first + 1);
    if (second > first && command.length() == second + 2) {
      int index = command.substring(first + 1, second).toInt();
      char flag = command[second + 1];
      if (index >= 0 && index < 5 && (flag == '0' || flag == '1')) {
        if (install) installed[index] = flag == '1';
        else enabled[index] = flag == '1';
        if (index == 0 && (!installed[0] || !enabled[0])) {
          targetAngle = currentAngle; targetOpen = false;
          servoMoving = false;
          returnAt = 0; returnAfterPress = false;
          if (servoAttached) { doorServo.detach(); servoAttached = false; }
        } else if (index == 0 && installed[0] && enabled[0] && !servoAttached) {
          doorServo.attach(SERVO_PIN, 500, 2400);
          servoAttached = true;
          currentAngle = reverseServo ? openAngle : restAngle;
          targetAngle = currentAngle;
          currentPulseUs = angleToPulse(currentAngle);
          startPulseUs = targetPulseUs = currentPulseUs;
          servoMoving = false;
          doorServo.writeMicroseconds(currentPulseUs);
        }
        for (int i = 0; i < 5; ++i) {
          char key[8];
          snprintf(key, sizeof(key), "i%d", i); prefs.putBool(key, installed[i]);
          snprintf(key, sizeof(key), "e%d", i); prefs.putBool(key, enabled[i]);
        }
        sendFlags();
      }
    }
  } else if (command.startsWith("SET_ANGLES:")) {
    int colon = command.indexOf(':', 11);
    int newRest = colon > 11 ? command.substring(11, colon).toInt() : -1;
    int newOpen = colon > 11 ? command.substring(colon + 1).toInt() : -1;
    if (colon > 11 && newRest >= 10 && newOpen <= 170 && newOpen >= newRest + 5) {
      restAngle = newRest; openAngle = newOpen;
      prefs.putInt("rest", restAngle); prefs.putInt("open", openAngle);
      moveServoSmoothly(targetOpen ? (reverseServo ? restAngle : openAngle)
        : (reverseServo ? openAngle : restAngle));
    } else notifyText("ERROR:BAD_ANGLES");
  } else if (parseSetting(command, "SET_REST_ANGLE:", value)) {
    if (value >= 10 && value <= openAngle - 5) {
      restAngle = value;
      prefs.putInt("rest", value);
      Serial.printf("Rest angle: %d\n", restAngle);
      if (targetOpen == reverseServo) moveServoSmoothly(value);
    }
  } else if (parseSetting(command, "SET_OPEN_ANGLE:", value)) {
    if (value >= restAngle + 5 && value <= 170) {
      openAngle = value;
      prefs.putInt("open", value);
      Serial.printf("Open angle: %d\n", openAngle);
      if (targetOpen != reverseServo) moveServoSmoothly(value);
    }
  } else if (parseSetting(command, "SET_SPEED:", value)) {
    if (value >= 5 && value <= 50) {
      servoDelayMs = value;
      prefs.putInt("speed", value);
      Serial.printf("Travel time per degree: %d ms\n", servoDelayMs);
    }
  } else if (parseSetting(command, "SET_PRESS_TIME:", value)) {
    if (value >= 200 && value <= 5000) {
      pressTimeMs = value;
      prefs.putInt("press", value);
      Serial.printf("Press time: %d ms\n", pressTimeMs);
    }
  } else if (parseSetting(command, "SET_ULTRA_PERIOD:", value) && value >= 100 && value <= 2000) {
    ultrasonicPeriodMs = value; prefs.putInt("period", value);
  } else if (parseSetting(command, "SET_ULTRA_FILTER:", value) && value <= 2) {
    ultrasonicFilter = value; prefs.putInt("filter", value);
  } else if (parseSetting(command, "SET_LED_HOLD:", value) && value >= 100 && value <= 10000) {
    ledHoldMs = value; prefs.putInt("ledhold", value);
  } else if (parseSetting(command, "SET_BUZZER_QUIET:", value) && value <= 1) {
    quietBuzzer = value == 1; prefs.putBool("quiet", quietBuzzer);
  } else if (parseSetting(command, "SET_BUTTON_BEEP:", value) && value <= 1) {
    buttonFeedback = value == 1; prefs.putBool("feedback", buttonFeedback);
  } else if (parseSetting(command, "SET_AUTO:", value) && value <= 1) {
    deviceAutoOpen = value == 1; prefs.putBool("auto", deviceAutoOpen);
    notifyText("MODE:" + String(value) + ":" + String(registrationMode ? 1 : 0));
  } else {
    notifyText("ERROR:BAD_COMMAND");
  }
}

void setup() {
  Serial.begin(115200);
  prefs.begin("smartdoor", false);
  for (int i = 0; i < 5; ++i) {
    char key[8];
    snprintf(key, sizeof(key), "i%d", i); installed[i] = prefs.getBool(key, installed[i]);
    snprintf(key, sizeof(key), "e%d", i); enabled[i] = prefs.getBool(key, enabled[i]);
  }
  restAngle = prefs.getInt("rest", 20); openAngle = prefs.getInt("open", 90);
  servoDelayMs = prefs.getInt("speed", 20); pressTimeMs = prefs.getInt("press", 1000);
  ultrasonicPeriodMs = prefs.getInt("period", 200);
  ultrasonicFilter = prefs.getInt("filter", 1); ledHoldMs = prefs.getInt("ledhold", 2000);
  quietBuzzer = prefs.getBool("quiet", false);
  buttonFeedback = prefs.getBool("feedback", true);
  deviceAutoOpen = prefs.getBool("auto", false);
  reverseServo = prefs.getBool("reverse", false);
  doorDisabled = prefs.getBool("disabled", false);
  pinMode(BUZZER_PIN, OUTPUT); digitalWrite(BUZZER_PIN, LOW);
  pinMode(LED_PIN, OUTPUT); digitalWrite(LED_PIN, LOW);
  pinMode(TRIG_PIN, OUTPUT); digitalWrite(TRIG_PIN, LOW);
  pinMode(ECHO_PIN, INPUT); pinMode(BUTTON_PIN, INPUT_PULLUP);
  attachInterrupt(digitalPinToInterrupt(ECHO_PIN), onEchoChange, CHANGE);
  commandQueue = xQueueCreate(20, sizeof(Command));
  if (commandQueue == nullptr) {
    Serial.println("Command queue allocation failed");
    while (true) delay(1000);
  }

  doorServo.setPeriodHertz(50);
  currentAngle = reverseServo ? openAngle : restAngle; targetAngle = currentAngle;
  currentPulseUs = angleToPulse(currentAngle);
  startPulseUs = targetPulseUs = currentPulseUs;
  if (installed[0] && enabled[0]) {
    doorServo.attach(SERVO_PIN, 500, 2400);
    servoAttached = true;
    doorServo.writeMicroseconds(currentPulseUs);
  }
  Serial.println("SERVO_OK");
  Serial.printf("Initial rest angle: %d, reverse: %d, opening disabled: %d\n",
    currentAngle, reverseServo, doorDisabled);

  BLEDevice::init(DEVICE_NAME);
  BLEDevice::setCustomGattsHandler(onGattsEvent);
  BLESecurity* security = new BLESecurity();
  security->setCapability(ESP_IO_CAP_NONE);
  security->setAuthenticationMode(true, false, true);
  Serial.println("BLE encrypted bonding enabled; hold physical button to enroll");
  bleServer = BLEDevice::createServer();
  bleServer->setCallbacks(new ServerCallbacks());
  BLEService* service = bleServer->createService(SERVICE_UUID);
  BLECharacteristic* commandCharacteristic = service->createCharacteristic(
    COMMAND_UUID, BLECharacteristic::PROPERTY_WRITE);
  commandCharacteristic->setCallbacks(new CommandCallbacks());
  commandCharacteristic->setAccessPermissions(ESP_GATT_PERM_WRITE_ENCRYPTED);
  statusCharacteristic = service->createCharacteristic(
    STATUS_UUID, BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY);
  statusCharacteristic->addDescriptor(new BLE2902());
  statusCharacteristic->setValue("READY");
  service->start();

  BLEAdvertising* advertising = BLEDevice::getAdvertising();
  advertising->addServiceUUID(SERVICE_UUID);
  advertising->setScanResponse(true);
  BLEDevice::startAdvertising();
  Serial.println("BLE started: SmartDoorESP32");
}

void loop() {
  if (restartAdvertising) {
    restartAdvertising = false;
    BLEDevice::startAdvertising();
    Serial.println("Advertising restarted");
  }

  const unsigned long now = millis();
  Command item;
  if (xQueueReceive(commandQueue, &item, 0) == pdTRUE) processCommand(String(item.text));
  if (servoMoving && now - lastFrameAt >= 20) {
    lastFrameAt = now;
    const float progress = min(1.0f,
      (float)(now - motionStartedAt) / (float)motionDurationMs);
    const float eased = progress * progress * (3.0f - 2.0f * progress);
    currentPulseUs = startPulseUs +
      (int)lroundf((targetPulseUs - startPulseUs) * eased);
    doorServo.writeMicroseconds(currentPulseUs);
    currentAngle = (int)lroundf((currentPulseUs - 500) * 180.0f / 1900.0f);
    if (now - lastStatusAt >= 200) {
      lastStatusAt = now;
      sendState();
    }
    if (progress >= 1.0f) {
      currentPulseUs = targetPulseUs;
      currentAngle = targetAngle;
      servoMoving = false;
      sendState();
      if (targetOpen && returnAfterPress) returnAt = now + pressTimeMs;
    }
  }

  if (returnAt != 0 && (int32_t)(now - returnAt) >= 0) {
    returnAt = 0;
    setDoorTarget(false, false);
  }

  processButton(now);
  processLed(now);
  processUltrasonic(now);
  if (buzzerOutput && (int32_t)(now - buzzerUntil) >= 0) {
    digitalWrite(BUZZER_PIN, LOW); buzzerOutput = false;
    notifyText("BUZZER:0:" + String(lastBeepMs));
  }
  if (!buzzerOutput && (int32_t)(now - beepPhaseUntil) >= 0) {
    if (beepPulsesLeft > 0) {
      beep(beepPulseMs, true);
      beepPulsesLeft--;
      beepPhaseUntil = now + beepPulseMs + beepGapMs;
    } else if (beepFinalMs > 0) {
      int duration = beepFinalMs;
      beepFinalMs = 0;
      beep(duration, true);
    }
  }
  if (emergencyAlert && !buzzerOutput && (int32_t)(now - emergencyNextBeepAt) >= 0) {
    beep(130, true);
    emergencyNextBeepAt = now + 700;
  }
  if (phoneConnected && now - lastSystemAt >= 5000) {
    lastSystemAt = now; notifyText("UPTIME:" + String(now / 1000));
  }
  delay(2);
}
