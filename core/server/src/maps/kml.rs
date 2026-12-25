use std::collections::HashMap;
use std::fmt::Write;

use roxmltree::{Document, Node, ParsingOptions};

use super::drawing::{Drawing, GroundImage, Pin, Place, Stroke, Zone};
use super::{NotAMap, Result};
use crate::tiles::Area;

const LINE: &str = "#eceeeaff";
const FILL: &str = "#eceeea33";
const WIDTH: f32 = 2.0;
/// Больше точек не нарисует ни телефон, ни браузер.
const MAX_PLACES: usize = 2_000_000;

pub struct Kml {
    pub name: Option<String>,
    /// Картинки пока названы так, как в самом файле.
    pub drawing: Drawing,
}

#[derive(Clone, Default)]
struct Style {
    color: Option<String>,
    width: Option<f32>,
    fill: Option<String>,
}

/// Читает из KML то, что можно нарисовать: картинки на земле, точки, линии и зоны.
pub fn read(text: &str) -> Result<Kml> {
    // Своё описание документа нужно только для «бомб» из вложенных сущностей.
    let options = ParsingOptions { allow_dtd: false, nodes_limit: 20_000_000, ..ParsingOptions::default() };
    let document = Document::parse_with_options(text, options).map_err(|error| NotAMap::new(format!("Файл KML испорчен: {error}")))?;
    let root = document.root();
    let styles = read_styles(root);

    let mut drawing = Drawing { images: all(root, "GroundOverlay").filter_map(read_image).collect(), ..Drawing::default() };
    let mut left = MAX_PLACES;
    for mark in all(root, "Placemark") {
        let named = || text_of(mark, "styleUrl").and_then(|url| styles.get(url.trim_start_matches('#')).cloned());
        let style = child(mark, "Style").map(read_style).or_else(named).unwrap_or_default();
        let color = style.color.unwrap_or_else(|| LINE.into());
        let title = text_of(mark, "name").unwrap_or_default();

        drawing.pins.extend(all(mark, "Point").filter_map(|point| Some(Pin { place: *places(point).first()?, title: title.to_owned() })));
        let lines = all(mark, "LineString").map(places).chain(all(mark, "Track").map(track_places)).filter(|line| line.len() > 1);
        let width = style.width.unwrap_or(WIDTH).clamp(0.5, 20.0);
        drawing.strokes.extend(lines.map(|places| Stroke { places, color: color.clone(), width }));
        let edges = all(mark, "Polygon").filter_map(|area| Some(places(all(area, "outerBoundaryIs").next()?))).filter(|edge| edge.len() > 2);
        let fill = style.fill.unwrap_or_else(|| FILL.into());
        drawing.areas.extend(edges.map(|edge| Zone { edge, fill: fill.clone(), line: color.clone() }));

        let used = drawing.strokes.last().map_or(0, |line| line.places.len()) + drawing.areas.last().map_or(0, |area| area.edge.len()) + 1;
        left = left.checked_sub(used).ok_or_else(|| NotAMap::new("В файле слишком много точек."))?;
    }
    let name = all(root, "Document").next().and_then(|document| text_of(document, "name")).map(str::to_owned);
    Ok(Kml { name, drawing })
}

/// Записывает карту обратно в KML. Картинки ищутся рядом, в папке `files`.
pub fn write(name: &str, drawing: &Drawing) -> String {
    let mut out = String::from(r#"<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2"><Document>"#);
    let line = |places: &[Place]| places.iter().map(|place| format!("{:.8},{:.8}", place.lon, place.lat)).collect::<Vec<_>>().join(" ");
    let mut put = |text: std::fmt::Arguments| out.write_fmt(text).expect("запись в строку не ошибается");
    put(format_args!("<name>{}</name>", escape(name)));
    for image in &drawing.images {
        let [top_left, top_right, bottom_right, bottom_left] = image.corners;
        let quad = line(&[bottom_left, bottom_right, top_right, top_left]);
        put(format_args!("<GroundOverlay><Icon><href>files/{}</href></Icon><gx:LatLonQuad><coordinates>{quad}</coordinates></gx:LatLonQuad></GroundOverlay>", image.file));
    }
    for pin in &drawing.pins {
        put(format_args!("<Placemark><name>{}</name><Point><coordinates>{}</coordinates></Point></Placemark>", escape(&pin.title), line(&[pin.place])));
    }
    for stroke in &drawing.strokes {
        let (color, width, places) = (kml_color(&stroke.color), stroke.width, line(&stroke.places));
        put(format_args!("<Placemark><Style><LineStyle><color>{color}</color><width>{width}</width></LineStyle></Style><LineString><coordinates>{places}</coordinates></LineString></Placemark>"));
    }
    for zone in &drawing.areas {
        let (color, fill, edge) = (kml_color(&zone.line), kml_color(&zone.fill), line(&zone.edge));
        put(format_args!("<Placemark><Style><LineStyle><color>{color}</color></LineStyle><PolyStyle><color>{fill}</color></PolyStyle></Style><Polygon><outerBoundaryIs><LinearRing><coordinates>{edge}</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>"));
    }
    out.push_str("</Document></kml>");
    out
}

fn read_image(overlay: Node) -> Option<GroundImage> {
    let file = text_of(child(overlay, "Icon")?, "href")?.to_owned();
    let corners = match child(overlay, "LatLonQuad").map(places) {
        // В KML углы идут против часовой стрелки от левого нижнего.
        Some(quad) if quad.len() >= 4 => [quad[3], quad[2], quad[1], quad[0]],
        _ => box_corners(child(overlay, "LatLonBox")?)?,
    };
    Some(GroundImage { file, corners })
}

fn box_corners(sides: Node) -> Option<[Place; 4]> {
    let side = |name| text_of(sides, name)?.parse::<f64>().ok().filter(|value| value.is_finite());
    let area = Area { south: side("south")?, west: side("west")?, north: side("north")?, east: side("east")? };
    area.is_valid().then(|| turned_corners(&area, side("rotation").unwrap_or(0.0)))
}

/// Поворачивает прямоугольник вокруг его середины. Градус долготы короче градуса широты, это учтено.
pub fn turned_corners(area: &Area, counter_clockwise: f64) -> [Place; 4] {
    let (lat, lon) = ((area.south + area.north) / 2.0, (area.west + area.east) / 2.0);
    let (sin, cos) = counter_clockwise.to_radians().sin_cos();
    let squeeze = lat.to_radians().cos();
    let (width, height) = ((area.east - area.west) / 2.0 * squeeze, (area.north - area.south) / 2.0);
    [(-1.0, 1.0), (1.0, 1.0), (1.0, -1.0), (-1.0, -1.0)].map(|(right, up)| {
        let (x, y) = (right * width, up * height);
        Place { lat: lat + x * sin + y * cos, lon: lon + (x * cos - y * sin) / squeeze }
    })
}

fn read_styles(root: Node) -> HashMap<String, Style> {
    let id = |node: &Node| node.attribute("id").map(str::to_owned);
    let mut styles: HashMap<String, Style> = all(root, "Style").filter_map(|style| Some((id(&style)?, read_style(style)))).collect();
    let mapped: Vec<_> = all(root, "StyleMap")
        .filter_map(|map| {
            let normal = all(map, "Pair").find(|pair| text_of(*pair, "key") == Some("normal"))?;
            let named = || styles.get(text_of(normal, "styleUrl")?.trim_start_matches('#')).cloned();
            Some((id(&map)?, child(normal, "Style").map(read_style).or_else(named)?))
        })
        .collect();
    styles.extend(mapped);
    styles
}

fn read_style(style: Node) -> Style {
    let (line, area) = (child(style, "LineStyle"), child(style, "PolyStyle"));
    let fill = match area {
        Some(area) if text_of(area, "fill") == Some("0") => Some("#00000000".into()),
        area => area.and_then(|area| read_color(text_of(area, "color")?)),
    };
    Style {
        color: line.and_then(|line| read_color(text_of(line, "color")?)),
        width: line.and_then(|line| text_of(line, "width")?.parse().ok()),
        fill,
    }
}

/// В KML цвет записан как прозрачность, синий, зелёный, красный.
fn read_color(text: &str) -> Option<String> {
    let value = u32::from_str_radix(text.trim_start_matches('#'), 16).ok().filter(|_| text.trim_start_matches('#').len() == 8)?;
    let [alpha, blue, green, red] = value.to_be_bytes();
    Some(format!("#{red:02x}{green:02x}{blue:02x}{alpha:02x}"))
}

fn kml_color(color: &str) -> String {
    let part = |from: usize| color.get(from..from + 2).unwrap_or("ff");
    format!("{}{}{}{}", part(7), part(5), part(3), part(1))
}

fn track_places(track: Node) -> Vec<Place> {
    all(track, "coord").filter_map(|coord| place(coord.text()?.split_whitespace())).collect()
}

fn places(node: Node) -> Vec<Place> {
    all(node, "coordinates").filter_map(|list| list.text()).flat_map(str::split_whitespace).filter_map(|item| place(item.split(','))).collect()
}

fn place<'a>(mut parts: impl Iterator<Item = &'a str>) -> Option<Place> {
    let (lon, lat) = (parts.next()?.parse().ok()?, parts.next()?.parse().ok()?);
    let place = Place { lat, lon };
    ((-90.0..=90.0).contains(&place.lat) && (-180.0..=180.0).contains(&place.lon)).then_some(place)
}

/// Приставка `gx:` не важна: имена у нужных нам тегов разные.
fn all<'a, 'b>(node: Node<'a, 'b>, tag: &'static str) -> impl Iterator<Item = Node<'a, 'b>> {
    node.descendants().filter(move |node| node.tag_name().name() == tag)
}

fn child<'a, 'b>(node: Node<'a, 'b>, tag: &str) -> Option<Node<'a, 'b>> {
    node.children().find(|node| node.tag_name().name() == tag)
}

fn text_of<'a>(node: Node<'a, '_>, tag: &str) -> Option<&'a str> {
    child(node, tag)?.text().map(str::trim).filter(|text| !text.is_empty())
}

fn escape(text: &str) -> String {
    text.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;")
}

#[cfg(test)]
mod tests {
    use super::*;

    const SAMPLE: &str = r##"<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2"><Document>
        <name>Полигон &amp; лес</name>
        <Style id="red"><LineStyle><color>ff0000ff</color><width>4</width></LineStyle><PolyStyle><color>800000ff</color></PolyStyle></Style>
        <StyleMap id="map"><Pair><key>normal</key><styleUrl>#red</styleUrl></Pair></StyleMap>
        <GroundOverlay><Icon><href>a.png</href></Icon><LatLonBox><north>60.8</north><south>60.7</south><east>28.9</east><west>28.7</west></LatLonBox></GroundOverlay>
        <Placemark><name>Штаб</name><Point><coordinates>28.8,60.75,0</coordinates></Point></Placemark>
        <Placemark><styleUrl>#map</styleUrl><LineString><coordinates>28.7,60.7 28.8,60.8</coordinates></LineString></Placemark>
        <Placemark><styleUrl>#red</styleUrl><Polygon><outerBoundaryIs><LinearRing><coordinates>28.7,60.7 28.8,60.8 28.9,60.7</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>
    </Document></kml>"##;

    #[test]
    fn everything_drawable_is_read_and_survives_writing() {
        let kml = read(SAMPLE).unwrap();
        assert_eq!(kml.name.as_deref(), Some("Полигон & лес"));
        let drawing = kml.drawing;
        assert_eq!((drawing.images.len(), drawing.pins.len(), drawing.strokes.len(), drawing.areas.len()), (1, 1, 1, 1));
        assert_eq!((drawing.strokes[0].color.as_str(), drawing.strokes[0].width), ("#ff0000ff", 4.0));
        assert_eq!(drawing.areas[0].fill, "#ff000080");

        let again = read(&write("Полигон & лес", &drawing)).unwrap().drawing;
        assert_eq!(again.images[0].file, "files/a.png");
        assert_eq!((again.pins, again.strokes, again.areas), (drawing.pins, drawing.strokes, drawing.areas));
    }

    #[test]
    fn entity_bomb_is_refused() {
        let bomb = r#"<!DOCTYPE k [<!ENTITY a "aaaa"><!ENTITY b "&a;&a;&a;">]><kml><name>&b;</name></kml>"#;
        assert!(read(bomb).is_err());
    }
}
