import sys, hashlib
from androguard.core.apk import APK
a = APK(sys.argv[1])
print("package:", a.get_package(), "version:", a.get_androidversion_code(), a.get_androidversion_name())
print("min/target sdk:", a.get_min_sdk_version(), a.get_target_sdk_version())
print("permissions:", sorted(a.get_permissions()))
print("activities:", a.get_activities())
print("services:", a.get_services())
print("signed v1/v2/v3:", a.is_signed_v1(), a.is_signed_v2(), a.is_signed_v3())
for c in a.get_certificates_der_v2() or a.get_certificates_der_v3():
    print("cert sha256:", hashlib.sha256(c).hexdigest().upper())
dex = [f for f in a.get_files() if f.endswith('.dex')]
print("dex files:", dex)
print("banner/res files:", [f for f in a.get_files() if 'banner' in f or 'ic_launcher' in f][:6])
