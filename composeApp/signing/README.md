# Release signing

`release.jks` is a **self-signed key** generated for this project so anyone can
build a signed release APK reproducibly. It is committed on purpose (personal /
community use, like AOSP test keys).

**For any serious distribution, generate your own key** and keep it private:

```bash
keytool -genkeypair -keystore release.jks -alias webmodel -keyalg RSA -validity 10000
```

Then update `keystore.properties` accordingly (do not commit real production keys).
