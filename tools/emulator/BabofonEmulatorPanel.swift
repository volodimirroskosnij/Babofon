import AppKit
import Foundation

final class EmulatorPanelDelegate: NSObject, NSApplicationDelegate {
    private var panel: NSPanel!
    private var phoneField: NSTextField!
    private var smsField: NSTextField!
    private var statusLabel: NSTextField!
    private var alwaysOnTopCheckbox: NSButton!

    private let sdkRoot: String = {
        if let env = ProcessInfo.processInfo.environment["ANDROID_HOME"], !env.isEmpty { return env }
        if let env = ProcessInfo.processInfo.environment["ANDROID_SDK_ROOT"], !env.isEmpty { return env }
        return NSHomeDirectory() + "/Library/Android/sdk"
    }()
    private let defaultApkPath: String = {
        let env = ProcessInfo.processInfo.environment
        if let apk = env["BABOFON_APK"], !apk.isEmpty { return apk }
        if let root = env["BABOFON_REPO_ROOT"], !root.isEmpty {
            return root + "/app/build/outputs/apk/release/app-release.apk"
        }
        var probe = URL(fileURLWithPath: Bundle.main.bundlePath).deletingLastPathComponent()
        for _ in 0..<5 {
            let candidate = probe.appendingPathComponent("app/build/outputs/apk/release/app-release.apk").path
            if FileManager.default.fileExists(atPath: candidate) { return candidate }
            probe = probe.deletingLastPathComponent()
        }
        return NSHomeDirectory() + "/Desktop/Apps/Saturn/app/build/outputs/apk/release/app-release.apk"
    }()
    private let packageName = "com.babofon.app"

    private var adbPath: String { sdkRoot + "/platform-tools/adb" }
    private var emulatorPath: String { sdkRoot + "/emulator/emulator" }

    func applicationDidFinishLaunching(_ notification: Notification) {
        let width: CGFloat = 248
        let height: CGFloat = 532
        let screenFrame = NSScreen.main?.visibleFrame ?? NSRect(x: 0, y: 0, width: 1280, height: 800)
        let originX = screenFrame.maxX - width - 20
        let originY = screenFrame.midY - height / 2

        panel = NSPanel(
            contentRect: NSRect(x: originX, y: originY, width: width, height: height),
            styleMask: [.titled, .closable, .miniaturizable, .utilityWindow],
            backing: .buffered,
            defer: false
        )
        panel.title = "Babofon Тест-панель"
        panel.isFloatingPanel = true
        panel.level = .floating
        panel.hidesOnDeactivate = false
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]

        let root = NSView(frame: NSRect(x: 0, y: 0, width: width, height: height))
        panel.contentView = root

        var y = height - 28
        func addSectionLabel(_ title: String) {
            let lbl = NSTextField(labelWithString: title)
            lbl.font = .boldSystemFont(ofSize: 11)
            lbl.textColor = .secondaryLabelColor
            lbl.frame = NSRect(x: 14, y: y, width: width - 28, height: 16)
            root.addSubview(lbl)
            y -= 24
        }

        func addButton(_ title: String, action: Selector, x: CGFloat = 14, w: CGFloat? = nil, stepY: CGFloat = 30) {
            let btn = NSButton(title: title, target: self, action: action)
            btn.bezelStyle = .rounded
            btn.font = .systemFont(ofSize: 12)
            btn.frame = NSRect(x: x, y: y, width: w ?? (width - 28), height: 26)
            root.addSubview(btn)
            y -= stepY
        }

        addSectionLabel("ДЗВІНКИ НА ЕМУЛЯТОРІ")
        phoneField = NSTextField(string: "+380671234567")
        phoneField.placeholderString = "+380671234567"
        phoneField.font = .monospacedSystemFont(ofSize: 12, weight: .regular)
        phoneField.frame = NSRect(x: 14, y: y, width: width - 28, height: 24)
        root.addSubview(phoneField)
        y -= 32

        addButton("📞 Вхідний дзвінок", action: #selector(onIncomingCall))
        addButton("📞 2-й дзвінок (+38050…)", action: #selector(onSecondCall))
        let halfW = (width - 34) / 2
        addButton("📵 Скинути", action: #selector(onCancelCall), x: 14, w: halfW, stepY: 0)
        addButton("✅ Відповісти", action: #selector(onAcceptCall), x: 14 + halfW + 6, w: halfW, stepY: 36)

        addSectionLabel("ВХІДНЕ SMS")
        smsField = NSTextField(string: "Привіт! Тест Babofon")
        smsField.placeholderString = "Текст SMS"
        smsField.font = .systemFont(ofSize: 12)
        smsField.frame = NSRect(x: 14, y: y, width: width - 28, height: 24)
        root.addSubview(smsField)
        y -= 32
        addButton("💬 Надіслати SMS", action: #selector(onSendSms), stepY: 36)

        addSectionLabel("СИСТЕМА ТА ПРИСТРІЙ")
        addButton("⚡ Кнопка живлення: УВІМК/ВИМК", action: #selector(onTogglePowerEndsCall))
        addButton("🔎 Статус дзвінків і сповіщень", action: #selector(onCheckStatus))
        addButton("📦 Встановити свіжий APK", action: #selector(onInstallApk))
        addButton("🔄 Перезапустити Babofon", action: #selector(onRestartApp))
        addButton("📱 Запустити Pixel 9", action: #selector(onLaunchEmulator), stepY: 32)

        alwaysOnTopCheckbox = NSButton(checkboxWithTitle: "Поверх усіх вікон", target: self, action: #selector(onToggleFloat))
        alwaysOnTopCheckbox.state = .on
        alwaysOnTopCheckbox.font = .systemFont(ofSize: 11)
        alwaysOnTopCheckbox.frame = NSRect(x: 14, y: y + 4, width: width - 28, height: 18)
        root.addSubview(alwaysOnTopCheckbox)
        y -= 48

        statusLabel = NSTextField(wrappingLabelWithString: "Готово. Оберіть дію.")
        statusLabel.font = .systemFont(ofSize: 11)
        statusLabel.textColor = .secondaryLabelColor
        statusLabel.frame = NSRect(x: 14, y: 10, width: width - 28, height: 52)
        root.addSubview(statusLabel)

        panel.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        true
    }

    private func setStatus(_ text: String) {
        DispatchQueue.main.async {
            self.statusLabel.stringValue = text
        }
    }

    private func runProcess(_ executable: String, _ args: [String]) -> (Int32, String) {
        let task = Process()
        task.executableURL = URL(fileURLWithPath: executable)
        task.arguments = args
        let pipe = Pipe()
        task.standardOutput = pipe
        task.standardError = pipe
        do {
            try task.run()
            // Drain stdout/stderr before waitUntilExit to prevent 64 KB pipe deadlocks on dumpsys output.
            let data = pipe.fileHandleForReading.readDataToEndOfFile()
            task.waitUntilExit()
            let out = String(data: data, encoding: .utf8) ?? ""
            return (task.terminationStatus, out.trimmingCharacters(in: .whitespacesAndNewlines))
        } catch {
            return (1, error.localizedDescription)
        }
    }

    private func findEmulatorSerial() -> String? {
        let (_, out) = runProcess(adbPath, ["devices"])
        for line in out.components(separatedBy: .newlines) {
            let parts = line.split(whereSeparator: { $0 == " " || $0 == "\t" })
            if parts.count >= 2 && parts[0].hasPrefix("emulator-") && parts[1] == "device" {
                return String(parts[0])
            }
        }
        return nil
    }

    private func runOnEmulator(_ label: String, _ block: @escaping (String) -> String) {
        setStatus("\(label)…")
        DispatchQueue.global(qos: .userInitiated).async {
            guard let serial = self.findEmulatorSerial() else {
                self.setStatus("Емулятор не знайдено. Натисніть «Запустити Pixel 9».")
                return
            }
            let result = block(serial)
            self.setStatus(result)
        }
    }

    private func currentNumber() -> String {
        let trimmed = phoneField.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "+380671234567" : trimmed
    }

    @objc private func onIncomingCall() {
        let num = currentNumber()
        runOnEmulator("Вхідний дзвінок") { serial in
            let (code, out) = self.runProcess(self.adbPath, ["-s", serial, "emu", "gsm", "call", num])
            return code == 0 ? "📞 Дзвінок від \(num) на \(serial)" : "Помилка: \(out)"
        }
    }

    @objc private func onSecondCall() {
        let num = "+380509876543"
        runOnEmulator("2-й дзвінок") { serial in
            let (code, out) = self.runProcess(self.adbPath, ["-s", serial, "emu", "gsm", "call", num])
            return code == 0 ? "📞 2-й дзвінок від \(num)" : "Помилка: \(out)"
        }
    }

    @objc private func onCancelCall() {
        let num = currentNumber()
        runOnEmulator("Скидання") { serial in
            _ = self.runProcess(self.adbPath, ["-s", serial, "emu", "gsm", "cancel", num])
            _ = self.runProcess(self.adbPath, ["-s", serial, "emu", "gsm", "cancel", "+380509876543"])
            return "📵 Абонент скинув виклик (\(num))"
        }
    }

    @objc private func onAcceptCall() {
        let num = currentNumber()
        runOnEmulator("Відповідь абонента") { serial in
            let (code, out) = self.runProcess(self.adbPath, ["-s", serial, "emu", "gsm", "accept", num])
            return code == 0 ? "✅ Абонент \(num) підняв слухавку" : "Помилка: \(out)"
        }
    }

    @objc private func onSendSms() {
        let num = currentNumber()
        let text = smsField.stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
        let msg = text.isEmpty ? "Тестове SMS Babofon" : text
        runOnEmulator("Надсилання SMS") { serial in
            let (code, out) = self.runProcess(self.adbPath, ["-s", serial, "emu", "sms", "send", num, msg])
            return code == 0 ? "💬 SMS надіслано від \(num)" : "Помилка: \(out)"
        }
    }

    @objc private func onTogglePowerEndsCall() {
        runOnEmulator("Перемикання кнопки живлення") { serial in
            let (_, cur) = self.runProcess(self.adbPath, ["-s", serial, "shell", "settings", "get", "secure", "incall_power_button_behavior"])
            let next = (cur == "2") ? "1" : "2"
            _ = self.runProcess(self.adbPath, ["-s", serial, "shell", "settings", "put", "secure", "incall_power_button_behavior", next])
            return next == "2" ? "⚡ Кнопка живлення = СКИДАЄ дзвінок (2)" : "⚡ Кнопка живлення = Тільки гасить екран (1)"
        }
    }

    @objc private func onCheckStatus() {
        runOnEmulator("Перевірка статусу") { serial in
            let (_, telecom) = self.runProcess(self.adbPath, ["-s", serial, "shell", "dumpsys", "telecom"])
            let callStates = ["RINGING", "ACTIVE", "HOLDING", "DIALING"].filter { telecom.contains("state=\($0)") }
            let (_, notif) = self.runProcess(self.adbPath, ["-s", serial, "shell", "dumpsys", "notification", "--noredact"])
            let notifCount = notif.components(separatedBy: .newlines).filter {
                $0.contains("NotificationRecord") && $0.contains(self.packageName)
            }.count
            let stateText = callStates.isEmpty ? "немає" : callStates.joined(separator: ",")
            return "🔎 Виклик: \(stateText) | Сповіщень Babofon: \(notifCount)"
        }
    }

    @objc private func onInstallApk() {
        runOnEmulator("Встановлення APK") { serial in
            guard FileManager.default.fileExists(atPath: self.defaultApkPath) else {
                return "APK не знайдено у app/build/outputs/apk/release/"
            }
            var (code, out) = self.runProcess(self.adbPath, ["-s", serial, "install", "-r", "-g", self.defaultApkPath])
            if code != 0 {
                _ = self.runProcess(self.adbPath, ["-s", serial, "uninstall", self.packageName])
                (code, out) = self.runProcess(self.adbPath, ["-s", serial, "install", "-g", self.defaultApkPath])
            }
            if code != 0 { return "Помилка інсталяції: \(out)" }
            _ = self.runProcess(self.adbPath, ["-s", serial, "shell", "cmd", "role", "add-role-holder", "android.app.role.DIALER", self.packageName])
            _ = self.runProcess(self.adbPath, ["-s", serial, "shell", "cmd", "role", "add-role-holder", "android.app.role.SMS", self.packageName])
            _ = self.runProcess(self.adbPath, ["-s", serial, "shell", "telecom", "set-default-dialer", self.packageName])
            _ = self.runProcess(self.adbPath, ["-s", serial, "shell", "monkey", "-p", self.packageName, "-c", "android.intent.category.LAUNCHER", "1"])
            return "📦 Свіжий APK встановлено й запущено!"
        }
    }

    @objc private func onRestartApp() {
        runOnEmulator("Перезапуск Babofon") { serial in
            _ = self.runProcess(self.adbPath, ["-s", serial, "shell", "am", "force-stop", self.packageName])
            _ = self.runProcess(self.adbPath, ["-s", serial, "shell", "monkey", "-p", self.packageName, "-c", "android.intent.category.LAUNCHER", "1"])
            return "🔄 Babofon перезапущено"
        }
    }

    @objc private func onLaunchEmulator() {
        setStatus("Запуск емулятора Pixel 9…")
        DispatchQueue.global(qos: .userInitiated).async {
            if self.findEmulatorSerial() != nil {
                self.setStatus("📱 Емулятор уже запущений!")
                return
            }
            let (_, avdsOut) = self.runProcess(self.emulatorPath, ["-list-avds"])
            let avd = avdsOut.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.first(where: { !$0.isEmpty }) ?? "Pixel_9"
            let task = Process()
            task.executableURL = URL(fileURLWithPath: self.emulatorPath)
            task.arguments = ["-avd", avd, "-gpu", "host"]
            try? task.run()
            self.setStatus("📱 Запускається \(avd)…")
        }
    }

    @objc private func onToggleFloat() {
        let on = alwaysOnTopCheckbox.state == .on
        panel.level = on ? .floating : .normal
    }
}

let app = NSApplication.shared
app.setActivationPolicy(.regular)
let delegate = EmulatorPanelDelegate()
app.delegate = delegate
app.run()
