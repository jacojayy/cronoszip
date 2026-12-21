use cronos_vpn::{VpnConfig, generate_keypair, open_udp_socket, start_tunnel, status_json, stop_tunnel};
use jni::JNIEnv;
use jni::objects::{JObject, JString};
use jni::sys::{JNI_FALSE, JNI_TRUE, jboolean, jint, jstring};

fn new_string(env: &mut JNIEnv<'_>, value: String) -> jstring {
    match env.new_string(value) {
        Ok(string) => string.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn read_string(env: &mut JNIEnv<'_>, value: &JString<'_>) -> Result<String, String> {
    env.get_string(value)
        .map(|string| string.into())
        .map_err(|error| error.to_string())
}

#[no_mangle]
pub extern "system" fn Java_herz_cronos_utility_engine_NativeBridge_nativeVpnGenerateKey<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jstring {
    match generate_keypair() {
        Ok((private_key, public_key)) => {
            let payload = serde_json::json!({
                "privateKey": private_key,
                "publicKey": public_key,
            })
            .to_string();
            new_string(&mut env, payload)
        }
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalStateException", format!("{error:#}"));
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_herz_cronos_utility_engine_NativeBridge_nativeVpnOpenSocket<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    endpoint: JString<'local>,
) -> jint {
    let endpoint = match read_string(&mut env, &endpoint) {
        Ok(value) => value,
        Err(error) => {
            let _ = env.throw_new("java/io/IOException", error);
            return -1;
        }
    };
    match open_udp_socket(&endpoint) {
        Ok(fd) => fd,
        Err(error) => {
            let _ = env.throw_new("java/io/IOException", format!("{error:#}"));
            -1
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_herz_cronos_utility_engine_NativeBridge_nativeVpnStart<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    tun_fd: jint,
    udp_fd: jint,
    config: JString<'local>,
) -> jboolean {
    let config = match read_string(&mut env, &config) {
        Ok(value) => value,
        Err(error) => {
            let _ = env.throw_new("java/io/IOException", error);
            return JNI_FALSE;
        }
    };
    let parsed: VpnConfig = match serde_json::from_str(&config) {
        Ok(value) => value,
        Err(error) => {
            let _ = env.throw_new("java/io/IOException", format!("invalid VPN config: {error}"));
            return JNI_FALSE;
        }
    };
    match start_tunnel(tun_fd, udp_fd, parsed) {
        Ok(()) => JNI_TRUE,
        Err(error) => {
            let _ = env.throw_new("java/io/IOException", format!("{error:#}"));
            JNI_FALSE
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_herz_cronos_utility_engine_NativeBridge_nativeVpnStop<'local>(
    _env: JNIEnv<'local>,
    _this: JObject<'local>,
) {
    stop_tunnel();
}

#[no_mangle]
pub extern "system" fn Java_herz_cronos_utility_engine_NativeBridge_nativeVpnStatus<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jstring {
    new_string(&mut env, status_json())
}
