#![forbid(unsafe_code)]

pub fn is_video_id(id: String) -> Result<bool, String> {
    Ok(id.len() == 11
        && id
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'_' | b'-')))
}
