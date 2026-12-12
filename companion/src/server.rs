use crate::{audio, clipboard, identity::Identity, platform, text_input};
use anyhow::{bail, Context, Result};
use serde::Deserialize;
use std::{
    io::{Read, Write},
    net::{IpAddr, Ipv4Addr, Shutdown, TcpListener, TcpStream},
    sync::{
        atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering},
        Arc, Mutex,
    },
    thread,
    time::{Duration, Instant},
};

// Prefer an interface with a default route over host-only VM adapters.
// Networks without a gateway can still pair over a private LAN.
pub fn pairing_host() -> Option<Ipv4Addr> {
    private_ipv4(local_ip_address::local_ip().ok()).or_else(|| {
        let interfaces = local_ip_address::list_afinet_netifas().ok()?;
        private_ipv4(interfaces.into_iter().map(|(_, address)| address))
    })
}

fn private_ipv4(addresses: impl IntoIterator<Item = IpAddr>) -> Option<Ipv4Addr> {
    addresses.into_iter().find_map(|address| match address {
        IpAddr::V4(ip) if ip.is_private() => Some(ip),
        _ => None,
    })
}

pub struct App {
    pub identity: Identity,
    pub outputs: Vec<String>,
    pub output: Mutex<String>,
    pub status: Mutex<String>,
    pub audio_active: AtomicBool,
    pub dropped: Arc<AtomicU64>,
    connections: AtomicUsize,
    controls: AtomicUsize,
}
impl App {
    pub fn new(identity: Identity) -> Result<Arc<Self>> {
        let outputs = audio::outputs()?;
        let saved = std::fs::read(crate::identity::directory()?.join("output.json"))
            .ok()
            .and_then(|data| serde_json::from_slice::<String>(&data).ok())
            .filter(|name| outputs.contains(name));
        let output = saved
            .or_else(|| {
                outputs
                    .iter()
                    .find(|n| n.to_lowercase().contains("cable input"))
                    .cloned()
            })
            .unwrap_or_default();
        Ok(Arc::new(Self {
            identity,
            outputs,
            output: Mutex::new(output),
            status: Mutex::new("Ожидание телефона".into()),
            audio_active: AtomicBool::new(false),
            dropped: Arc::new(AtomicU64::new(0)),
            connections: AtomicUsize::new(0),
            controls: AtomicUsize::new(0),
        }))
    }
    pub fn phone_connections(&self) -> usize {
        self.controls.load(Ordering::SeqCst) + usize::from(self.audio_active.load(Ordering::SeqCst))
    }
    pub fn select_output(&self, name: String) -> Result<()> {
        std::fs::write(
            crate::identity::directory()?.join("output.json"),
            serde_json::to_vec(&name)?,
        )?;
        *self.output.lock().unwrap() = name;
        self.status("Выход сохранён. Применится при следующем подключении");
        Ok(())
    }
    pub fn status(&self, text: impl Into<String>) {
        *self.status.lock().unwrap() = text.into();
    }
}
#[derive(Deserialize)]
struct Hello {
    token: String,
    kind: String,
    #[serde(default)]
    watch_text_focus: bool,
}
struct TextConnection {
    id: u64,
    socket: TcpStream,
    cancelled: Arc<AtomicBool>,
}
static TEXT_CONNECTION: Mutex<Option<TextConnection>> = Mutex::new(None);
static TEXT_HANDSHAKE: Mutex<()> = Mutex::new(());
static TEXT_ID: AtomicU64 = AtomicU64::new(1);
struct TextRegistration(u64);
impl Drop for TextRegistration {
    fn drop(&mut self) {
        let mut current = TEXT_CONNECTION.lock().unwrap();
        if current.as_ref().is_some_and(|active| active.id == self.0) {
            *current = None;
        }
    }
}
fn open_text(socket: &TcpStream) -> Result<(text_input::Session, TextRegistration), &'static str> {
    // Only authenticated requests reach this function. A new explicit session can
    // replace a half-open connection without replaying any old fragment.
    let _handshake = TEXT_HANDSHAKE.lock().unwrap();
    if let Some(previous) = TEXT_CONNECTION.lock().unwrap().take() {
        previous.cancelled.store(true, Ordering::SeqCst);
        let _ = previous.socket.shutdown(Shutdown::Both);
    }
    let cancelled = Arc::new(AtomicBool::new(false));
    let began = Instant::now();
    let session = loop {
        match text_input::Session::begin(cancelled.clone()) {
            Err("input_busy") if began.elapsed() < Duration::from_millis(1500) => {
                thread::sleep(Duration::from_millis(10))
            }
            result => break result?,
        }
    };
    let id = TEXT_ID.fetch_add(1, Ordering::SeqCst);
    *TEXT_CONNECTION.lock().unwrap() = Some(TextConnection {
        id,
        socket: socket.try_clone().map_err(|_| "connection_lost")?,
        cancelled,
    });
    Ok((session, TextRegistration(id)))
}
pub fn read_line(reader: &mut impl Read) -> Result<Vec<u8>> {
    let mut data = Vec::new();
    let mut b = [0];
    loop {
        reader.read_exact(&mut b)?;
        if b[0] == b'\n' {
            return Ok(data);
        }
        if data.len() >= 1024 {
            bail!("Request too large")
        }
        data.push(b[0]);
    }
}
pub fn start(app: Arc<App>) -> Result<()> {
    let listener = TcpListener::bind(("0.0.0.0", 54346)).context("Port 54346 is already in use")?;
    thread::spawn(move || {
        for socket in listener.incoming() {
            let Ok(socket) = socket else { continue };
            if app.connections.fetch_add(1, Ordering::SeqCst) >= 8 {
                app.connections.fetch_sub(1, Ordering::SeqCst);
                continue;
            }
            let app = app.clone();
            thread::spawn(move || {
                let _ = session(socket, &app);
                app.connections.fetch_sub(1, Ordering::SeqCst);
            });
        }
    });
    Ok(())
}
fn session(socket: TcpStream, app: &App) -> Result<()> {
    socket.set_nodelay(true)?;
    socket.set_read_timeout(Some(Duration::from_secs(5)))?;
    socket.set_write_timeout(Some(Duration::from_secs(3)))?;
    let connection = rustls::ServerConnection::new(app.identity.tls.clone())?;
    let mut stream = rustls::StreamOwned::new(connection, socket);
    let hello: Hello = serde_json::from_slice(&read_line(&mut stream)?)?;
    if !app.identity.accepts(&hello.token) {
        bail!("Unauthenticated client");
    }
    match hello.kind.as_str() {
        "control" => {
            stream.write_all(b"OK\n")?;
            serde_json::to_writer(
                &mut stream,
                &serde_json::json!({"capabilities": capabilities()}),
            )?;
            stream.write_all(b"\n")?;
            stream.flush()?;
            #[cfg(windows)]
            let focus = if hello.watch_text_focus {
                crate::text_focus::Monitor::start()
            } else {
                None
            };
            #[cfg(not(windows))]
            let _ = hello.watch_text_focus;
            #[cfg(windows)]
            let mut last_focus = None;
            let mut previous = None;
            let mut heartbeat = Instant::now();
            app.controls.fetch_add(1, Ordering::SeqCst);
            if !app.audio_active.load(Ordering::SeqCst) {
                app.status("Телефон подключён");
            }
            struct Control<'a>(&'a App);
            impl Drop for Control<'_> {
                fn drop(&mut self) {
                    if self.0.controls.fetch_sub(1, Ordering::SeqCst) == 1
                        && !self.0.audio_active.load(Ordering::SeqCst)
                    {
                        self.0.status("Ожидание телефона");
                    }
                }
            }
            let _control = Control(app);
            loop {
                #[cfg(windows)]
                if let Some(ref focus) = focus {
                    if let Some(current) = focus.snapshot() {
                        if last_focus != Some(current) {
                            serde_json::to_writer(
                                &mut stream,
                                &serde_json::json!({"text_focus":current.0,"editable":current.1}),
                            )?;
                            stream.write_all(b"\n")?;
                            stream.flush()?;
                            last_focus = Some(current);
                        }
                    }
                }
                let state = platform::keyboard_state();
                if state != previous {
                    if let Some(ref state) = state {
                        let mut data = serde_json::to_vec(state)?;
                        data.push(b'\n');
                        stream.write_all(&data)?;
                        stream.flush()?;
                    }
                    previous = state;
                }
                if heartbeat.elapsed() >= Duration::from_secs(3) {
                    stream.write_all(b"{\"ping\":true}\n")?;
                    stream.flush()?;
                    heartbeat = Instant::now();
                }
                thread::sleep(Duration::from_millis(150));
            }
        }
        "clipboard" => {
            if clipboard::capabilities().is_empty() {
                stream.write_all(b"ERROR Clipboard is not supported on this PC\n")?;
                stream.flush()?;
                return Ok(());
            }
            stream.write_all(b"OK\n")?;
            stream.flush()?;
            clipboard::receive(&mut stream)?;
            Ok(())
        }
        "text_input_v4" => {
            match open_text(&stream.sock) {
                Ok((session, _registration)) => {
                    // The phone closes this explicit session on leaving the editor.
                    // A replacement authenticated session shuts down the old socket.
                    stream.sock.set_read_timeout(None)?;
                    stream.write_all(b"OK\n")?;
                    stream.flush()?;
                    text_input::receive(&mut stream, session)?;
                }
                Err(error) => {
                    writeln!(stream, "ERROR {error}")?;
                    stream.flush()?;
                }
            }
            Ok(())
        }
        "audio" => {
            if app.audio_active.swap(true, Ordering::SeqCst) {
                bail!("Microphone already connected");
            }
            struct Active<'a>(&'a AtomicBool);
            impl Drop for Active<'_> {
                fn drop(&mut self) {
                    self.0.store(false, Ordering::SeqCst);
                }
            }
            let _active = Active(&app.audio_active);
            let output = app.output.lock().unwrap().clone();
            if output.is_empty() {
                stream.write_all(b"ERROR Select CABLE Input on PC\n")?;
                stream.flush()?;
                bail!("No audio output selected");
            }
            stream.write_all(b"OK\n")?;
            stream.flush()?;
            app.status("Микрофон подключён");
            let result = audio::receive(&mut stream, &output, app.dropped.clone());
            if let Err(error) = &result {
                if error.downcast_ref::<std::io::Error>().is_none() {
                    app.status(format!("Ошибка микрофона: {error}"));
                    return result;
                }
            }
            app.status(if app.controls.load(Ordering::SeqCst) > 0 {
                "Телефон подключён"
            } else {
                "Ожидание телефона"
            });
            result
        }
        _ => bail!("Unknown connection kind"),
    }
}
fn capabilities() -> Vec<&'static str> {
    let mut values = clipboard::capabilities().to_vec();
    if cfg!(windows) {
        values.push("native_text_v4");
    }
    values
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn pairing_uses_the_routed_lan_before_virtual_adapters() {
        let lan = Ipv4Addr::new(10, 0, 0, 8);
        let vm = Ipv4Addr::new(192, 168, 56, 1);
        assert_eq!(private_ipv4([lan.into(), vm.into()]), Some(lan));
        let public = IpAddr::from([203, 0, 113, 1]);
        assert_eq!(private_ipv4([public, vm.into()]), Some(vm));
        assert_eq!(
            private_ipv4([public, Ipv4Addr::LOCALHOST.into(), "::1".parse().unwrap()]),
            None
        );
    }
    #[test]
    fn rejects_unbounded_requests() {
        assert!(read_line(&mut &vec![b'x'; 1026][..]).is_err());
    }
    #[test]
    fn preserves_binary_payload() {
        let mut r = &b"hello\n\x00\x01"[..];
        assert_eq!(read_line(&mut r).unwrap(), b"hello");
        assert_eq!(r, b"\x00\x01");
    }
}
