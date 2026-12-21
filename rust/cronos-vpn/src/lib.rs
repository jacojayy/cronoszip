//! Cloudflare WARP / WireGuard tunnel runtime shared by the Android JNI bridge and the CI probe.

use std::fs::File;
use std::io::{self, Read};
use std::net::{IpAddr, ToSocketAddrs, UdpSocket};
use std::os::fd::{AsRawFd, FromRawFd, IntoRawFd, OwnedFd, RawFd};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use anyhow::{anyhow, bail, Context, Result};
use base64::Engine;
use boringtun::noise::{Tunn, TunnResult};
use boringtun::x25519::{PublicKey, StaticSecret};
use serde::{Deserialize, Serialize};

const B64: base64::engine::general_purpose::GeneralPurpose = base64::engine::general_purpose::STANDARD;
const MTU_BUFFER: usize = 65535 + 32;
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(5);

#[derive(Clone, Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VpnConfig {
    pub private_key: String,
    pub peer_public_key: String,
    #[serde(default)]
    pub preshared_key: Option<String>,
}

#[derive(Clone, Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
struct VpnStatus {
    connected: bool,
    handshake_age_ms: Option<u64>,
    tx_bytes: u64,
    rx_bytes: u64,
    last_error: Option<String>,
}

struct Session {
    stop: Arc<AtomicBool>,
    handle: JoinHandle<()>,
}

static STATUS: OnceLock<Mutex<VpnStatus>> = OnceLock::new();
static SESSION: OnceLock<Mutex<Option<Session>>> = OnceLock::new();

fn status_cell() -> &'static Mutex<VpnStatus> {
    STATUS.get_or_init(|| Mutex::new(VpnStatus::default()))
}

fn session_cell() -> &'static Mutex<Option<Session>> {
    SESSION.get_or_init(|| Mutex::new(None))
}

pub fn generate_keypair() -> Result<(String, String)> {
    let secret_bytes = random_bytes::<32>()?;
    let secret = StaticSecret::from(secret_bytes);
    let public = PublicKey::from(&secret);
    Ok((B64.encode(secret_bytes), B64.encode(public.to_bytes())))
}

fn random_bytes<const N: usize>() -> Result<[u8; N]> {
    let mut bytes = [0u8; N];
    let mut source = File::open("/dev/urandom").context("opening /dev/urandom")?;
    source.read_exact(&mut bytes).context("reading random bytes")?;
    Ok(bytes)
}

fn decode_key(value: &str, label: &str) -> Result<[u8; 32]> {
    let raw = B64
        .decode(value.trim())
        .with_context(|| format!("decoding {label}"))?;
    raw.as_slice()
        .try_into()
        .map_err(|_| anyhow!("{label} must be 32 bytes"))
}

/// Creates a connected, non-blocking UDP socket and returns its raw descriptor.
/// Android calls `VpnService.protect(fd)` before passing it back to `start_tunnel`.
pub fn open_udp_socket(endpoint: &str) -> Result<i32> {
    let addrs: Vec<_> = endpoint
        .to_socket_addrs()
        .with_context(|| format!("resolving WARP endpoint {endpoint}"))?
        .collect();
    let addr = addrs
        .iter()
        .find(|addr| addr.is_ipv4())
        .or_else(|| addrs.first())
        .copied()
        .ok_or_else(|| anyhow!("WARP endpoint {endpoint} returned no addresses"))?;
    let bind_addr = if addr.is_ipv4() { "0.0.0.0:0" } else { "[::]:0" };
    let socket = UdpSocket::bind(bind_addr).context("binding UDP socket")?;
    socket
        .connect(addr)
        .with_context(|| format!("connecting UDP socket to {addr}"))?;
    socket.set_nonblocking(true).context("making UDP socket non-blocking")?;
    Ok(socket.into_raw_fd())
}

pub fn start_tunnel(tun_fd: i32, udp_fd: i32, config: VpnConfig) -> Result<()> {
    // Validate the key material up front so bad input never hands ownership of fds to a thread.
    decode_key(&config.private_key, "private key")?;
    decode_key(&config.peer_public_key, "peer public key")?;
    if let Some(psk) = config.preshared_key.as_deref().filter(|v| !v.trim().is_empty()) {
        decode_key(psk, "preshared key")?;
    }

    let mut guard = session_cell().lock().unwrap_or_else(|e| e.into_inner());
    if let Some(existing) = guard.as_ref() {
        if !existing.handle.is_finished() {
            bail!("A WireGuard tunnel is already running");
        }
        if let Some(old) = guard.take() {
            old.stop.store(true, Ordering::Relaxed);
            let _ = old.handle.join();
        }
    }

    {
        let mut status = status_cell().lock().unwrap_or_else(|e| e.into_inner());
        *status = VpnStatus::default();
    }

    let stop = Arc::new(AtomicBool::new(false));
    let stop_thread = stop.clone();
    let handle = thread::Builder::new()
        .name("cronos-warp".into())
        .spawn(move || {
            let outcome = run_tunnel(tun_fd, udp_fd, config, stop_thread);
            match outcome {
                Ok(()) => set_disconnected(),
                Err(error) => set_fatal_error(format!("{error:#}")),
            }
        })
        .context("spawning WireGuard thread")?;
    *guard = Some(Session { stop, handle });
    Ok(())
}

pub fn stop_tunnel() {
    let session = {
        let mut guard = session_cell().lock().unwrap_or_else(|e| e.into_inner());
        guard.take()
    };
    if let Some(session) = session {
        session.stop.store(true, Ordering::Relaxed);
        if session.handle.thread().id() != thread::current().id() {
            let _ = session.handle.join();
        }
    }
    set_disconnected();
}

pub fn status_json() -> String {
    let status = status_cell().lock().unwrap_or_else(|e| e.into_inner()).clone();
    serde_json::to_string(&status).unwrap_or_else(|_| "{}".to_string())
}

fn set_disconnected() {
    let mut status = status_cell().lock().unwrap_or_else(|e| e.into_inner());
    status.connected = false;
    status.handshake_age_ms = None;
}

fn set_fatal_error(message: String) {
    let mut status = status_cell().lock().unwrap_or_else(|e| e.into_inner());
    status.connected = false;
    status.handshake_age_ms = None;
    status.last_error = Some(message);
}

fn publish_status(connected: bool, age_ms: Option<u64>, tx_bytes: u64, rx_bytes: u64) {
    let mut status = status_cell().lock().unwrap_or_else(|e| e.into_inner());
    status.connected = connected;
    status.handshake_age_ms = age_ms;
    status.tx_bytes = tx_bytes;
    status.rx_bytes = rx_bytes;
}

fn set_nonblocking(fd: RawFd) -> Result<()> {
    unsafe {
        let flags = libc::fcntl(fd, libc::F_GETFL);
        if flags < 0 {
            return Err(io::Error::last_os_error()).context("reading fd flags");
        }
        if libc::fcntl(fd, libc::F_SETFL, flags | libc::O_NONBLOCK) < 0 {
            return Err(io::Error::last_os_error()).context("setting non-blocking fd");
        }
    }
    Ok(())
}

enum Action {
    Done,
    Sent(Vec<u8>),
    Tunnel(Vec<u8>),
    Err(String),
}

fn to_action(result: TunnResult<'_>) -> Action {
    match result {
        TunnResult::Done => Action::Done,
        TunnResult::Err(error) => Action::Err(format!("{error:?}")),
        TunnResult::WriteToNetwork(packet) => Action::Sent(packet.to_vec()),
        TunnResult::WriteToTunnelV4(packet, _) | TunnResult::WriteToTunnelV6(packet, _) => {
            Action::Tunnel(packet.to_vec())
        }
    }
}

fn send_packet(udp: &UdpSocket, packet: &[u8]) -> Result<()> {
    match udp.send(packet) {
        Ok(_) => Ok(()),
        Err(error)
            if error.kind() == io::ErrorKind::WouldBlock
                || error.kind() == io::ErrorKind::Interrupted =>
        {
            Ok(())
        }
        Err(error) => Err(error).context("sending WireGuard datagram"),
    }
}

fn write_tun(fd: RawFd, packet: &[u8]) {
    unsafe {
        let _ = libc::write(fd, packet.as_ptr() as *const libc::c_void, packet.len());
    }
}

fn feed_datagram(
    tunn: &mut Tunn,
    udp: &UdpSocket,
    tun_fd: RawFd,
    src: Option<IpAddr>,
    datagram: &[u8],
    out: &mut [u8],
) -> Result<()> {
    let mut input: Option<&[u8]> = Some(datagram);
    for _ in 0..32 {
        let action = {
            let result = tunn.decapsulate(src, input.unwrap_or(&[]), out);
            to_action(result)
        };
        input = None;
        match action {
            Action::Sent(packet) => {
                send_packet(udp, &packet)?;
                // WireGuard may have queued packets to send; drain them in order.
                continue;
            }
            Action::Tunnel(packet) => write_tun(tun_fd, &packet),
            Action::Done | Action::Err(_) => {}
        }
        break;
    }
    Ok(())
}

fn run_tunnel(tun_fd: RawFd, udp_fd: RawFd, config: VpnConfig, stop: Arc<AtomicBool>) -> Result<()> {
    let tun = unsafe { OwnedFd::from_raw_fd(tun_fd) };
    let udp = unsafe { UdpSocket::from_raw_fd(udp_fd) };
    set_nonblocking(tun.as_raw_fd()).context("making TUN non-blocking")?;
    udp.set_nonblocking(true).context("making UDP socket non-blocking")?;

    let private = decode_key(&config.private_key, "private key")?;
    let peer_public = decode_key(&config.peer_public_key, "peer public key")?;
    let preshared = match config.preshared_key.as_deref().filter(|v| !v.trim().is_empty()) {
        Some(value) => Some(decode_key(value, "preshared key")?),
        None => None,
    };
    let index = u32::from_le_bytes(random_bytes::<4>()?);
    let mut tunn = Tunn::new(
        StaticSecret::from(private),
        PublicKey::from(peer_public),
        preshared,
        Some(25),
        index,
        None,
    );

    let peer_ip = udp.peer_addr().ok().map(|addr| addr.ip());
    let mut out = vec![0u8; MTU_BUFFER];
    let mut tun_buf = vec![0u8; 65535];
    let mut net_buf = vec![0u8; 65535];

    let mut tx_bytes = 0u64;
    let mut rx_bytes = 0u64;

    // Kick off the handshake immediately.
    let action = {
        let result = tunn.format_handshake_initiation(&mut out, false);
        to_action(result)
    };
    if let Action::Sent(packet) = action {
        tx_bytes += packet.len() as u64;
        send_packet(&udp, &packet)?;
    }
    let mut last_init = Instant::now();
    let mut last_timer = Instant::now();

    while !stop.load(Ordering::Relaxed) {
        let mut poll_fds = [
            libc::pollfd {
                fd: tun.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: udp.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
        ];
        let ready = unsafe { libc::poll(poll_fds.as_mut_ptr(), 2, 250) };
        if ready < 0 {
            let error = io::Error::last_os_error();
            if error.kind() == io::ErrorKind::Interrupted {
                continue;
            }
            return Err(error).context("polling VPN descriptors");
        }

        if ready > 0 {
            let tun_error = libc::POLLERR | libc::POLLHUP | libc::POLLNVAL;
            if poll_fds[0].revents & tun_error != 0 {
                return Err(anyhow!("TUN interface closed unexpectedly"));
            }
            if poll_fds[1].revents & tun_error != 0 {
                return Err(anyhow!("WARP UDP socket closed unexpectedly"));
            }
            if poll_fds[0].revents & libc::POLLIN != 0 {
                loop {
                    let len = unsafe {
                        libc::read(
                            tun.as_raw_fd(),
                            tun_buf.as_mut_ptr() as *mut libc::c_void,
                            tun_buf.len(),
                        )
                    };
                    if len <= 0 {
                        break;
                    }
                    let action = {
                        let result = tunn.encapsulate(&tun_buf[..len as usize], &mut out);
                        to_action(result)
                    };
                    if let Action::Sent(packet) = action {
                        tx_bytes += packet.len() as u64;
                        send_packet(&udp, &packet)?;
                    }
                }
            }
            if poll_fds[1].revents & libc::POLLIN != 0 {
                loop {
                    match udp.recv(&mut net_buf) {
                        Ok(len) if len > 0 => {
                            rx_bytes += len as u64;
                            feed_datagram(
                                &mut tunn,
                                &udp,
                                tun.as_raw_fd(),
                                peer_ip,
                                &net_buf[..len],
                                &mut out,
                            )?;
                        }
                        Ok(_) => break,
                        Err(error) if error.kind() == io::ErrorKind::WouldBlock => break,
                        Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
                        Err(error) => return Err(error).context("receiving WireGuard datagram"),
                    }
                }
            }
        }

        let now = Instant::now();
        if now.duration_since(last_timer) >= Duration::from_millis(200) {
            let action = {
                let result = tunn.update_timers(&mut out);
                to_action(result)
            };
            if let Action::Sent(packet) = action {
                tx_bytes += packet.len() as u64;
                send_packet(&udp, &packet)?;
            }
            last_timer = now;

            let age_ms = tunn
                .time_since_last_handshake()
                .map(|duration| duration.as_millis() as u64);
            let connected = age_ms.is_some_and(|age| age < 180_000);
            publish_status(connected, age_ms, tx_bytes, rx_bytes);
        }

        if tunn.time_since_last_handshake().is_none()
            && now.duration_since(last_init) >= HANDSHAKE_TIMEOUT
        {
            let action = {
                let result = tunn.format_handshake_initiation(&mut out, true);
                to_action(result)
            };
            if let Action::Sent(packet) = action {
                tx_bytes += packet.len() as u64;
                send_packet(&udp, &packet)?;
            }
            last_init = now;
        }
    }

    // Explicitly drop the descriptors before the thread exits.
    drop(tun);
    drop(udp);
    Ok(())
}
