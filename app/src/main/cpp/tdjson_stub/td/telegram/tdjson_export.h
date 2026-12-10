#pragma once
// TDLib generates this file during its own build; only the export marker is in it. Shipping the two
// lines here keeps the APK independent of how the prebuilt archive was packaged (the real header,
// td_json_client.h, still comes from the pinned TDLib source tree).
#ifndef TDJSON_EXPORT
#define TDJSON_EXPORT
#endif
