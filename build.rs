fn main() {
    println!("cargo:rerun-if-changed=assets/duopad.ico");
    println!("cargo:rerun-if-changed=web");
    println!("cargo:rerun-if-changed=apk/duopad-controller.apk");

    #[cfg(windows)]
    {
        let mut resource = winresource::WindowsResource::new();
        resource.set_icon("assets/duopad.ico");
        resource.set("ProductName", "DuoPad");
        resource.set(
            "FileDescription",
            "DuoPad - two-player phone gamepad bridge",
        );
        resource.set("LegalCopyright", "MIT License");
        // Request administrator privileges in release builds so the firewall
        // rule can be added without a separate UAC prompt every time.
        if std::env::var("PROFILE").unwrap_or_default() == "release" {
            resource.set_manifest(
                r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<assembly xmlns="urn:schemas-microsoft-com:asm.v1" manifestVersion="1.0">
  <trustInfo xmlns="urn:schemas-microsoft-com:asm.v3">
    <security>
      <requestedPrivileges>
        <requestedExecutionLevel level="requireAdministrator" uiAccess="false"/>
      </requestedPrivileges>
    </security>
  </trustInfo>
</assembly>"#,
            );
        }
        if let Err(error) = resource.compile() {
            println!("cargo:warning=failed to embed the DuoPad resources: {error}");
        }
    }
}
