use std::io::Cursor;

use image::{DynamicImage, ImageFormat, ImageReader, Limits};

use super::{NotAMap, Result};

/// Больше не покажет видеочип.
const MAX_SIDE: u32 = 8_192;
const MAX_MEMORY: u64 = 1024 * 1024 * 1024;
const THUMBNAIL: u32 = 256;

pub struct Picture {
    /// То, что показывает страница. Слишком большая картинка уменьшена.
    pub shown: Vec<u8>,
    pub extension: &'static str,
    pub width: u32,
    pub height: u32,
    pub thumbnail: Vec<u8>,
}

/// Проверяет, что это действительно картинка, и готовит её к показу.
pub fn read(bytes: Vec<u8>) -> Result<Picture> {
    let not_a_picture = || NotAMap::new("Картинка не открылась. Подойдут PNG, JPG и WebP.");
    let mut reader = ImageReader::new(Cursor::new(&bytes)).with_guessed_format()?;
    let format = reader.format().ok_or_else(not_a_picture)?;
    let extension = match format {
        ImageFormat::Png => "png",
        ImageFormat::Jpeg => "jpg",
        ImageFormat::WebP => "webp",
        _ => return Err(not_a_picture()),
    };
    let mut limits = Limits::default();
    limits.max_alloc = Some(MAX_MEMORY);
    reader.limits(limits);
    let picture = reader.decode().map_err(|error| match error {
        image::ImageError::Limits(_) => NotAMap::new("Картинка слишком большая."),
        _ => not_a_picture(),
    })?;
    let thumbnail = encode(&picture.thumbnail(THUMBNAIL, THUMBNAIL), ImageFormat::Png)?;
    let (width, height) = (picture.width(), picture.height());
    if width.max(height) <= MAX_SIDE {
        return Ok(Picture { shown: bytes, extension, width, height, thumbnail });
    }
    let small = picture.thumbnail(MAX_SIDE, MAX_SIDE);
    Ok(Picture { shown: encode(&small, format)?, extension, width: small.width(), height: small.height(), thumbnail })
}

fn encode(picture: &DynamicImage, format: ImageFormat) -> Result<Vec<u8>> {
    let mut out = Cursor::new(Vec::new());
    picture.write_to(&mut out, format).map_err(|_| NotAMap::new("Картинка не уменьшилась."))?;
    Ok(out.into_inner())
}
