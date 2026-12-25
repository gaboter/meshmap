//! Кладёт в программу значок и сведения о версии: их показывает Проводник.

fn main() {
    println!("cargo:rerun-if-changed=meshmap.ico");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let mut resource = winresource::WindowsResource::new();
        resource.set_icon_with_id("meshmap.ico", "1").set("FileDescription", "meshmap").set("ProductName", "meshmap");
        resource.compile().expect("windres не собрал значок");
    }
}
