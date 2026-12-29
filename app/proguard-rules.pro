# Keep the app small and dependency-free; nothing custom needs keeping.
-dontwarn org.json.**

# Tink (via androidx.security-crypto) references JSR-305 annotations that are
# compile-time only; they are not shipped, so R8 must not look for them.
-dontwarn javax.annotation.**
