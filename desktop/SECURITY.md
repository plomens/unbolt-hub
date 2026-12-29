# Security

Unbolt Hub desktop is a local control panel. It does not include telemetry or
remote command execution features beyond explicit user-triggered update checks
and package installs.

## Reporting

Report security issues privately to `root@getyahrootback.com`. Do not open
public issues for unpatched vulnerabilities.

## Release/security notes

- Package installs require explicit user confirmation in the UI.
- APK pushes/installs are user-confirmed and go over adb; they change the phone.
- Review release artifacts and checksums before publishing.
