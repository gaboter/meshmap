use std::path::Path;

use meshmap_crypto::{verify, Identity, MapHash, MapKeys, SIGNATURE_LEN};
use meshmap_proto::{DecodeError, PlayerId, Reader, Stamp, Writer};

/// Больше по Bluetooth не отдать за разумное время.
pub(crate) const MAX_BYTES: u64 = 20 * 1024 * 1024;
const MAX_NAME_BYTES: usize = 200;
const CONTEXT: &[u8] = b"meshmap/map-offer";

/// Как карту передвинули относительно её файла. Всё в плоскости Меркатора от её начала.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Placement {
    pub scale: f64,
    /// По часовой стрелке, градусы.
    pub turn: f64,
    pub dx: f64,
    pub dy: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct MapOffer {
    pub map: MapHash,
    pub bytes: u32,
    pub author: PlayerId,
    pub created: Stamp,
    pub place: Option<Placement>,
    pub opacity: f64,
    /// С расширением файла. Это только подпись, путём она не бывает.
    pub name: String,
}

/// Предложение с подписью автора: пересылать его могут все, а изменить никто.
#[derive(Debug, Clone, PartialEq)]
pub(crate) struct SignedOffer {
    pub offer: MapOffer,
    signature: [u8; SIGNATURE_LEN],
}

impl SignedOffer {
    pub fn new(offer: MapOffer, author: &Identity) -> Self {
        let signature = author.sign(&[CONTEXT, &offer.encode()].concat());
        Self { offer, signature }
    }

    pub fn seal(&self, keys: &MapKeys) -> Vec<u8> {
        keys.seal(&[&self.signature[..], &self.offer.encode()].concat(), CONTEXT)
    }

    /// `None`: предложение чужое, испорчено или автор мне пока незнаком.
    pub fn open(sealed: &[u8], keys: &MapKeys, public_key: impl Fn(PlayerId) -> Option<[u8; 32]>) -> Option<Self> {
        let plain = keys.open(sealed, CONTEXT)?;
        let (signature, body) = plain.split_at_checked(SIGNATURE_LEN)?;
        let signature = signature.try_into().ok()?;
        let offer = MapOffer::decode(body).ok().filter(MapOffer::is_sane)?;
        let key = public_key(offer.author)?;
        verify(offer.author, &key, &[CONTEXT, body].concat(), &signature).then_some(Self { offer, signature })
    }
}

impl MapOffer {
    /// Проверяет и то, что пришло из сети, и то, что просит сам игрок.
    pub fn is_sane(&self) -> bool {
        let placed = self.place.map_or(true, |place| {
            let Placement { scale, turn, dx, dy } = place;
            scale > 0.0 && [scale, turn, dx, dy].iter().all(|number| number.is_finite())
        });
        placed
            && (1..=MAX_BYTES).contains(&u64::from(self.bytes))
            && (0.0..=1.0).contains(&self.opacity)
            && !self.name.is_empty()
            && self.name.len() <= MAX_NAME_BYTES
            && !self.name.contains(is_forbidden)
    }

    fn encode(&self) -> Vec<u8> {
        let mut out = Writer::new();
        out.raw(&self.map).u32(self.bytes).u32(self.author.0).u32(self.created.secs());
        out.raw(&self.opacity.to_be_bytes()).u8(u8::from(self.place.is_some()));
        if let Some(Placement { scale, turn, dx, dy }) = self.place {
            [scale, turn, dx, dy].iter().for_each(|number| {
                out.raw(&number.to_be_bytes());
            });
        }
        out.raw(self.name.as_bytes());
        out.finish()
    }

    fn decode(bytes: &[u8]) -> Result<Self, DecodeError> {
        let mut input = Reader::new(bytes);
        let (map, bytes, author, created) = (input.array()?, input.u32()?, input.u32()?, input.u32()?);
        let mut number = || input.array().map(f64::from_be_bytes);
        let opacity = number()?;
        let place = match input.u8()? {
            0 => None,
            1 => {
                let mut number = || input.array().map(f64::from_be_bytes);
                Some(Placement { scale: number()?, turn: number()?, dx: number()?, dy: number()? })
            }
            other => return Err(DecodeError::UnknownValue(other)),
        };
        let name = std::str::from_utf8(input.rest()).map_err(|_| DecodeError::BadText)?.to_owned();
        Ok(Self { map, bytes, author: PlayerId(author), created: Stamp::from_secs(created), place, opacity, name })
    }
}

/// Имя, которое можно отправить: без знаков пути, не длиннее предела, расширение на месте.
pub(crate) fn tidy_name(name: &str) -> String {
    let name: String = name.trim().chars().map(|letter| if is_forbidden(letter) { '_' } else { letter }).collect();
    let extension = Path::new(&name).extension().and_then(|text| text.to_str()).filter(|text| text.len() <= 16);
    let tail = extension.map(|text| format!(".{text}")).unwrap_or_default();
    let stem = &name[..name.len() - tail.len()];
    let mut end = stem.len().min(MAX_NAME_BYTES - tail.len());
    while !stem.is_char_boundary(end) {
        end -= 1;
    }
    match &stem[..end] {
        "" => format!("map{tail}"),
        stem => format!("{stem}{tail}"),
    }
}

fn is_forbidden(letter: char) -> bool {
    letter.is_control() || matches!(letter, '/' | '\\')
}

#[cfg(test)]
mod tests {
    use meshmap_crypto::SquadKeys;

    use super::*;

    fn offer(author: &Identity) -> MapOffer {
        MapOffer {
            map: [3; 32],
            bytes: 5_000,
            author: author.id(),
            created: Stamp::from_secs(60),
            place: Some(Placement { scale: 1.5, turn: -10.0, dx: 0.01, dy: 0.0 }),
            opacity: 0.7,
            name: "Полигон.kmz".into(),
        }
    }

    #[test]
    fn offer_is_accepted_only_from_its_author() {
        let (author, liar) = (Identity::from_secret(&[1; 32]), Identity::from_secret(&[2; 32]));
        let squad = SquadKeys::derive(&[5; 32]);
        let keys = squad.maps();
        let known = |player| [&author, &liar].iter().find(|who| who.id() == player).map(|who| who.public_key());

        let signed = SignedOffer::new(offer(&author), &author);
        assert_eq!(SignedOffer::open(&signed.seal(keys), keys, known), Some(signed.clone()));
        assert_eq!(SignedOffer::open(&signed.seal(keys), keys, |_| None), None, "автор ещё незнаком");
        let forged = SignedOffer::new(offer(&author), &liar);
        assert_eq!(SignedOffer::open(&forged.seal(keys), keys, known), None);
        assert_eq!(SignedOffer::open(&signed.seal(SquadKeys::derive(&[6; 32]).maps()), keys, known), None);
    }

    #[test]
    fn impossible_offers_are_refused() {
        let author = Identity::from_secret(&[1; 32]);
        let bad = [
            MapOffer { bytes: 0, ..offer(&author) },
            MapOffer { bytes: MAX_BYTES as u32 + 1, ..offer(&author) },
            MapOffer { opacity: f64::NAN, ..offer(&author) },
            MapOffer { place: Some(Placement { scale: 0.0, turn: 0.0, dx: 0.0, dy: 0.0 }), ..offer(&author) },
            MapOffer { name: "../../карта.kmz".into(), ..offer(&author) },
            MapOffer { name: "я".repeat(101), ..offer(&author) },
        ];
        assert!(offer(&author).is_sane());
        assert!(bad.iter().all(|offer| !offer.is_sane()));
    }

    #[test]
    fn name_keeps_its_extension() {
        assert_eq!(tidy_name(" Полигон.kmz "), "Полигон.kmz");
        assert_eq!(tidy_name("a/b\\c\n.kml"), "a_b_c_.kml");
        assert_eq!(tidy_name(""), "map");
        let long = tidy_name(&format!("{}.mbtiles", "я".repeat(300)));
        assert!(long.len() <= MAX_NAME_BYTES && long.ends_with("я.mbtiles"));
    }
}
