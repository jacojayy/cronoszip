use std::env;
use std::io;
use std::net::{IpAddr, Ipv4Addr, ToSocketAddrs, UdpSocket};
use std::str::FromStr;
use std::time::{Duration, Instant};

use anyhow::{anyhow, bail, Context, Result};
use base64::Engine;
use boringtun::noise::{Tunn, TunnResult};
use boringtun::x25519::{PublicKey, StaticSecret};
use serde_json::json;

const B64: base64::engine::general_purpose::GeneralPurpose = base64::engine::general_purpose::STANDARD;
const DNS_TX_ID: u16 = 0xAB12;
const PROBE_SRC_PORT: u16 = 53123;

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

fn decode_key(value: &str, label: &str) -> Result<[u8; 32]> {
    let raw = B64
        .decode(value.trim())
        .with_context(|| format!("decoding {label}"))?;
    raw.as_slice()
        .try_into()
        .map_err(|_| anyhow!("{label} must be 32 bytes"))
}

fn checksum(data: &[u8]) -> u16 {
    let mut sum = 0u32;
    let mut index = 0usize;
    while index + 1 < data.len() {
        sum += u16::from_be_bytes([data[index], data[index + 1]]) as u32;
        index += 2;
    }
    if index < data.len() {
        sum += (data[index] as u32) << 8;
    }
    while (sum >> 16) != 0 {
        sum = (sum & 0xffff) + (sum >> 16);
    }
    !(sum as u16)
}

fn build_dns_query(id: u16) -> Vec<u8> {
    let mut dns = Vec::new();
    dns.extend_from_slice(&id.to_be_bytes());
    dns.extend_from_slice(&0x0100u16.to_be_bytes()); // standard query, recursion desired
    dns.extend_from_slice(&1u16.to_be_bytes()); // QDCOUNT
    dns.extend_from_slice(&[0, 0, 0, 0, 0, 0]); // ANCOUNT, NSCOUNT, ARCOUNT
    for label in ["example", "com"] {
        dns.push(label.len() as u8);
        dns.extend_from_slice(label.as_bytes());
    }
    dns.push(0);
    dns.extend_from_slice(&1u16.to_be_bytes()); // A
    dns.extend_from_slice(&1u16.to_be_bytes()); // IN
    dns
}

fn build_ipv4_udp(src: Ipv4Addr, dst: Ipv4Addr, payload: &[u8]) -> Vec<u8> {
    let total_len = (20 + 8 + payload.len()) as u16;
    let mut packet = vec![0u8; 20 + 8 + payload.len()];
    packet[0] = 0x45;
    packet[2..4].copy_from_slice(&total_len.to_be_bytes());
    packet[4..6].copy_from_slice(&0x1234u16.to_be_bytes());
    packet[6] = 0x40; // DF
    packet[8] = 64; // TTL
    packet[9] = 17; // UDP
    packet[12..16].copy_from_slice(&src.octets());
    packet[16..20].copy_from_slice(&dst.octets());
    let header_checksum = checksum(&packet[..20]);
    packet[10..12].copy_from_slice(&header_checksum.to_be_bytes());

    let udp = 20;
    packet[udp..udp + 2].copy_from_slice(&PROBE_SRC_PORT.to_be_bytes());
    packet[udp + 2..udp + 4].copy_from_slice(&53u16.to_be_bytes());
    let udp_len = (8 + payload.len()) as u16;
    packet[udp + 4..udp + 6].copy_from_slice(&udp_len.to_be_bytes());
    packet[udp + 8..].copy_from_slice(payload);
    packet
}

fn is_dns_response(packet: &[u8], id: u16) -> bool {
    if packet.len() < 28 || (packet[0] >> 4) != 4 {
        return false;
    }
    let ihl = ((packet[0] & 0x0f) as usize) * 4;
    if ihl < 20 || packet.len() < ihl + 8 + 12 || packet[9] != 17 {
        return false;
    }
    let udp = ihl;
    let src_port = u16::from_be_bytes([packet[udp], packet[udp + 1]]);
    let dst_port = u16::from_be_bytes([packet[udp + 2], packet[udp + 3]]);
    if src_port != 53 || dst_port != PROBE_SRC_PORT {
        return false;
    }
    let dns = udp + 8;
    let response_id = u16::from_be_bytes([packet[dns], packet[dns + 1]]);
    let flags = u16::from_be_bytes([packet[dns + 2], packet[dns + 3]]);
    response_id == id && (flags & 0x8000) != 0
}

fn send_action(action: Action, socket: &UdpSocket) -> Result<()> {
    match action {
        Action::Sent(packet) => {
            socket.send(&packet).context("sending datagram to WARP")?;
        }
        Action::Tunnel(packet) => {
            eprintln!("ignoring {} byte tunnel packet during handshake", packet.len());
        }
        Action::Done => {}
        Action::Err(error) => return Err(anyhow!("WireGuard error: {error}")),
    }
    Ok(())
}

fn pump(
    tunn: &mut Tunn,
    socket: &UdpSocket,
    src: Option<IpAddr>,
    datagram: &[u8],
    out: &mut [u8],
) -> Result<Option<Vec<u8>>> {
    let mut input: Option<&[u8]> = Some(datagram);
    let mut tunnel_packet = None;
    for _ in 0..32 {
        let action = {
            let result = tunn.decapsulate(src, input.unwrap_or(&[]), out);
            to_action(result)
        };
        input = None;
        match action {
            Action::Sent(packet) => {
                socket.send(&packet).context("sending WireGuard response")?;
                continue;
            }
            Action::Tunnel(packet) => {
                if tunnel_packet.is_none() {
                    tunnel_packet = Some(packet);
                }
            }
            Action::Err(_) | Action::Done => {}
        }
        break;
    }
    Ok(tunnel_packet)
}

fn run() -> Result<()> {
    let args: Vec<String> = env::args().collect();
    if args.iter().any(|arg| arg == "--keygen") {
        let (private_key, public_key) = cronos_vpn::generate_keypair()?;
        println!("{}", json!({ "privateKey": private_key, "publicKey": public_key }));
        return Ok(());
    }

    let private_key = env::var("WARP_PRIVATE_KEY").context("missing WARP_PRIVATE_KEY")?;
    let peer_public_key = env::var("WARP_PEER_PUBLIC_KEY").context("missing WARP_PEER_PUBLIC_KEY")?;
    let endpoint = env::var("WARP_ENDPOINT").unwrap_or_else(|_| "engage.cloudflareclient.com:2408".into());
    let address_v4 = env::var("WARP_ADDRESS_V4").unwrap_or_else(|_| "172.16.0.2".into());
    let preshared_key = env::var("WARP_PRESHARED_KEY").unwrap_or_default();

    let private = decode_key(&private_key, "private key")?;
    let peer_public = decode_key(&peer_public_key, "peer public key")?;
    let preshared = if preshared_key.trim().is_empty() {
        None
    } else {
        Some(decode_key(&preshared_key, "preshared key")?)
    };
    let src_v4 = Ipv4Addr::from_str(address_v4.trim())
        .with_context(|| format!("invalid WARP_ADDRESS_V4 {address_v4}"))?;

    let resolved: Vec<_> = endpoint
        .to_socket_addrs()
        .with_context(|| format!("resolving {endpoint}"))?
        .collect();
    let target = resolved
        .iter()
        .find(|addr| addr.is_ipv4())
        .or_else(|| resolved.first())
        .copied()
        .ok_or_else(|| anyhow!("endpoint {endpoint} returned no addresses"))?;
    let bind_addr = if target.is_ipv4() { "0.0.0.0:0" } else { "[::]:0" };
    let socket = UdpSocket::bind(bind_addr).context("binding probe UDP socket")?;
    socket.connect(target).context("connecting probe UDP socket")?;
    socket
        .set_read_timeout(Some(Duration::from_millis(500)))
        .context("setting probe socket timeout")?;

    let mut tunn = Tunn::new(
        StaticSecret::from(private),
        PublicKey::from(peer_public),
        preshared,
        Some(25),
        u32::from_le_bytes([0x12, 0x34, 0x56, 0x78]),
        None,
    );
    let mut out = vec![0u8; 65535 + 32];
    let mut net_buf = vec![0u8; 65535];

    let initial = {
        let result = tunn.format_handshake_initiation(&mut out, false);
        to_action(result)
    };
    send_action(initial, &socket)?;

    let handshake_deadline = Instant::now() + Duration::from_secs(20);
    let mut last_init = Instant::now();
    while tunn.time_since_last_handshake().is_none() {
        if Instant::now() >= handshake_deadline {
            bail!("WARP did not complete a WireGuard handshake within 20s");
        }
        match socket.recv(&mut net_buf) {
            Ok(len) if len > 0 => {
                let peer_ip = socket.peer_addr().ok().map(|addr| addr.ip());
                let _ = pump(&mut tunn, &socket, peer_ip, &net_buf[..len], &mut out)?;
            }
            Ok(_) => {}
            Err(error)
                if matches!(
                    error.kind(),
                    io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut | io::ErrorKind::Interrupted
                ) => {}
            Err(error) => return Err(error).context("receiving WARP handshake datagram"),
        }
        let now = Instant::now();
        let timer = {
            let result = tunn.update_timers(&mut out);
            to_action(result)
        };
        if !matches!(timer, Action::Err(_)) {
            let _ = send_action(timer, &socket);
        }
        if tunn.time_since_last_handshake().is_none()
            && now.duration_since(last_init) >= Duration::from_secs(3)
        {
            let resend = {
                let result = tunn.format_handshake_initiation(&mut out, true);
                to_action(result)
            };
            send_action(resend, &socket)?;
            last_init = now;
        }
    }
    println!("WireGuard handshake established with WARP");

    let query = build_dns_query(DNS_TX_ID);
    let probe_packet = build_ipv4_udp(src_v4, Ipv4Addr::new(1, 1, 1, 1), &query);

    let send_probe = |tunn: &mut Tunn, out: &mut [u8]| -> Result<()> {
        let action = {
            let result = tunn.encapsulate(&probe_packet, out);
            to_action(result)
        };
        send_action(action, &socket)
    };
    send_probe(&mut tunn, &mut out)?;

    let response_deadline = Instant::now() + Duration::from_secs(15);
    let mut last_probe = Instant::now();
    let mut probes_sent = 1;
    while Instant::now() < response_deadline {
        match socket.recv(&mut net_buf) {
            Ok(len) if len > 0 => {
                let peer_ip = socket.peer_addr().ok().map(|addr| addr.ip());
                if let Some(packet) =
                    pump(&mut tunn, &socket, peer_ip, &net_buf[..len], &mut out)?
                {
                    if is_dns_response(&packet, DNS_TX_ID) {
                        println!(
                            "WARP VPN OK: handshake succeeded and DNS answer returned through tunnel ({} bytes)",
                            packet.len()
                        );
                        return Ok(());
                    }
                }
            }
            Ok(_) => {}
            Err(error)
                if matches!(
                    error.kind(),
                    io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut | io::ErrorKind::Interrupted
                ) => {}
            Err(error) => return Err(error).context("receiving tunnel packet"),
        }
        let now = Instant::now();
        let timer = {
            let result = tunn.update_timers(&mut out);
            to_action(result)
        };
        if !matches!(timer, Action::Err(_)) {
            let _ = send_action(timer, &socket);
        }
        if now.duration_since(last_probe) >= Duration::from_secs(4) && probes_sent < 3 {
            send_probe(&mut tunn, &mut out)?;
            last_probe = now;
            probes_sent += 1;
        }
    }
    bail!("WARP handshake succeeded but no DNS response returned through the tunnel within 15s")
}

fn main() {
    if let Err(error) = run() {
        eprintln!("vpn-probe failed: {error:#}");
        std::process::exit(1);
    }
}
