use meshmap_crypto::fingerprint;
use meshmap_proto::PictureId;

pub fn picture_id(image: &[u8]) -> PictureId {
    PictureId(fingerprint(image))
}
