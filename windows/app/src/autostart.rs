//! #26: launch on Windows startup, toggleable in Settings, OFF by
//! default. Implemented with the per-user registry Run key via
//! reg.exe — no Tauri plugin and no new dependency needed:
//!   HKCU\Software\Microsoft\Windows\CurrentVersion\Run  value "LiTubeWindows"
//! Turning it off deletes the value. Nothing is written unless the
//! user flips the toggle on.

const RUN_KEY: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";
const VALUE_NAME: &str = "LiTubeWindows";

/// Is the Run value present (pointing at some LiTube exe)?
pub fn autostart_enabled() -> bool {
    #[cfg(windows)]
    {
        let out = std::process::Command::new("reg")
            .args(["query", RUN_KEY, "/v", VALUE_NAME])
            .output();
        match out {
            Ok(o) => o.status.success(),
            Err(_) => false,
        }
    }
    #[cfg(not(windows))]
    {
        false
    }
}

/// Enable (write the Run value for the current exe) or disable
/// (delete it; already-absent counts as success).
pub fn set_autostart(enabled: bool) -> Result<(), String> {
    #[cfg(windows)]
    {
        if enabled {
            let exe = std::env::current_exe()
                .map_err(|e| format!("تعذّر معرفة مسار البرنامج: {e}"))?;
            let value = format!("\"{}\"", exe.to_string_lossy());
            let out = std::process::Command::new("reg")
                .args([
                    "add", RUN_KEY, "/v", VALUE_NAME, "/t", "REG_SZ", "/d", &value, "/f",
                ])
                .output()
                .map_err(|e| format!("تعذّر تشغيل reg.exe: {e}"))?;
            if out.status.success() {
                Ok(())
            } else {
                Err("تعذّر تفعيل التشغيل مع بدء ويندوز".to_string())
            }
        } else {
            let out = std::process::Command::new("reg")
                .args(["delete", RUN_KEY, "/v", VALUE_NAME, "/f"])
                .output()
                .map_err(|e| format!("تعذّر تشغيل reg.exe: {e}"))?;
            // reg delete fails when the value is already gone — that
            // is exactly the state "off" wants, so accept it.
            if out.status.success() || !autostart_enabled() {
                Ok(())
            } else {
                Err("تعذّر إيقاف التشغيل مع بدء ويندوز".to_string())
            }
        }
    }
    #[cfg(not(windows))]
    {
        let _ = enabled;
        Err("التشغيل مع بدء النظام متاح على ويندوز فقط".to_string())
    }
}
