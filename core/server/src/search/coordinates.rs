/// Кусочек записи координат.
#[derive(Debug, Clone, Copy, PartialEq)]
enum Piece {
    Number(f64, Unit),
    Side { lat: bool, negative: bool },
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Unit {
    Degrees,
    Minutes,
    Seconds,
}

/// Широта или долгота, которую ещё собираем.
#[derive(Debug, Clone, Copy)]
struct Half {
    degrees: f64,
    rest: f64,
    side: Option<(bool, bool)>,
}

/// Разбирает координаты так, как их обычно копируют: `60.123, 30.456`, `60,123 30,456`,
/// `60°07′12″ с. ш. 30°15′00″ в. д.`, `N60.123 E30.456`. `None`, если это не координаты.
pub fn parse(text: &str) -> Option<(f64, f64)> {
    let pieces = split(text)?;
    let sides_first = matches!(pieces.first(), Some(Piece::Side { .. }));
    let mut halves: Vec<Half> = Vec::new();
    let mut waiting = None;
    for piece in pieces {
        match piece {
            Piece::Number(degrees, Unit::Degrees) => halves.push(Half { degrees, rest: 0.0, side: waiting.take() }),
            Piece::Number(value, unit) if (0.0..60.0).contains(&value) => {
                halves.last_mut()?.rest += value / if unit == Unit::Minutes { 60.0 } else { 3600.0 };
            }
            Piece::Number(..) => return None,
            Piece::Side { lat, negative } if sides_first => waiting = Some((lat, negative)),
            Piece::Side { lat, negative } => halves.last_mut()?.side = Some((lat, negative)),
        }
    }
    let [first, second] = halves[..] else { return None };
    // Сторона света важнее порядка: сначала могли написать долготу.
    let swapped = matches!(first.side, Some((false, _))) || matches!(second.side, Some((true, _)));
    let (lat, lon) = if swapped { (second.value(), first.value()) } else { (first.value(), second.value()) };
    ((-90.0..=90.0).contains(&lat) && (-180.0..=180.0).contains(&lon)).then_some((lat, lon))
}

impl Half {
    fn value(self) -> f64 {
        let value = self.degrees.abs() + self.rest;
        if self.degrees < 0.0 || matches!(self.side, Some((_, true))) { -value } else { value }
    }
}

fn split(text: &str) -> Option<Vec<Piece>> {
    // Запятая внутри числа значит дробь, только если точек нет.
    let comma_is_point = !text.contains('.') || text.contains("ш.");
    let signs: Vec<char> = text.to_uppercase().chars().collect();
    let mut pieces = Vec::new();
    let mut at = 0;
    while let Some(&sign) = signs.get(at) {
        let next_digit = signs.get(at + 1).is_some_and(char::is_ascii_digit);
        if sign.is_ascii_digit() || (matches!(sign, '-' | '+' | '−') && next_digit) {
            let start = at;
            at += 1;
            while let Some(&inside) = signs.get(at) {
                let point = inside == '.' || (inside == ',' && comma_is_point);
                if !(inside.is_ascii_digit() || (point && signs.get(at + 1).is_some_and(char::is_ascii_digit))) {
                    break;
                }
                at += 1;
            }
            let number: String = signs[start..at].iter().map(|sign| match sign { ',' => '.', '−' => '-', sign => *sign }).collect();
            pieces.push(Piece::Number(number.parse().ok()?, unit_after(&signs, &mut at)));
            continue;
        }
        match sign {
            'N' | 'С' => pieces.push(Piece::Side { lat: true, negative: false }),
            'S' | 'Ю' => pieces.push(Piece::Side { lat: true, negative: true }),
            'E' | 'В' => pieces.push(Piece::Side { lat: false, negative: false }),
            'W' | 'З' => pieces.push(Piece::Side { lat: false, negative: true }),
            // «с. ш.» и «в. д.»
            'Ш' | 'Д' if matches!(pieces.last(), Some(Piece::Side { .. })) => {}
            sign if sign.is_alphabetic() => return None,
            _ => {}
        }
        at += 1;
    }
    Some(pieces)
}

fn unit_after(signs: &[char], at: &mut usize) -> Unit {
    let mark = signs[*at..].iter().position(|sign| !sign.is_whitespace()).map(|skipped| *at + skipped);
    let (unit, length) = match mark.map(|mark| (signs[mark], signs.get(mark + 1))) {
        Some(('\'', Some('\''))) => (Unit::Seconds, 2),
        Some(('\'' | '′' | '’', _)) => (Unit::Minutes, 1),
        Some(('"' | '″' | '”', _)) => (Unit::Seconds, 1),
        _ => return Unit::Degrees,
    };
    *at = mark.unwrap_or(*at) + length;
    unit
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn usual_ways_to_write_coordinates() {
        for text in [
            "60.125, 30.25", "60.125 30.25", "60,125 30,25", "60.125,30.25", "60,125; 30,25", "N60.125 E30.25", "60.125N 30.25E",
            "60.125° 30.25°", "60°7'30\" 30°15'0\"", "60°7'30'' 30°15'0''", "60°07′30″ с. ш. 30°15′00″ в. д.", "E30.25 N60.125", "  60.125,  30.25 ",
        ] {
            let (lat, lon) = parse(text).unwrap_or_else(|| panic!("{text}"));
            assert!((lat - 60.125).abs() < 1e-9 && (lon - 30.25).abs() < 1e-9, "{text}: {lat} {lon}");
        }
        for text in ["33.5S, 70.25W", "-33.5, -70.25"] {
            assert_eq!(parse(text), Some((-33.5, -70.25)), "{text}");
        }
    }

    #[test]
    fn addresses_are_not_coordinates() {
        for text in ["Приозерск", "Ленина 5", "улица 1905 года", "95.0, 30.0", "60.1", "", "60 30 10"] {
            assert_eq!(parse(text), None, "{text}");
        }
    }
}
