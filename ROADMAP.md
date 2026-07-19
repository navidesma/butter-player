# what is the purpose of this project

develop a light weight video player for Android tablets, the idea is very simple it should support our required file and codec formats and should use hardware decoder and work well on xiaomi tablets, my tablet is Xiaomi pad 7 and it has Qualcomm SM7675-AB Snapdragon 7+ processor with Adreno 732 gpu, we should target for it

## supported video formats

mp4, mkv, (any other major video format you think should be supported and it is easy for us to implement)

## supported codecs

x264, x264, 10 bit variant of x264 and x265, multi audio channel variants

## target OS and minimum android version

Android 16 only: `minSdk 36`, `targetSdk 36`, and `compileSdk 36`. Backward compatibility is explicitly out of scope; do not add compatibility code or test older Android versions unless this decision changes.

## UI

it should be simple elegant, we can use as many android defaults as we want we don't care about the UI being special

## expected features

- good enough file explorer that can scan videos
- being able to resume video from where we were watching, also show how much of a video we have watched and also mark the last video that we have watched
- support subtitles, built in videos or seperate ones, be able to pickup subtitle automatically when it has the same name as the video and also a subtile picker, use Vazirmatn persian font by default which will be provided.
- quick timeline navigation, doable tap to move 5 seconds back and forth, also high performant navigation when swiping, holding hand for 2x speed.
- multi audio and multi subtitle stack support (not that we show both of them but to switch between them)

## implementation direction

- Build a native Kotlin/Jetpack Compose app using Media3/ExoPlayer and Android `MediaCodec` hardware decoding where supported.
- Optimize and validate on the Xiaomi Pad 7 and the existing Android 16 tablet virtual device. Emulator validation is useful for UI and basic playback, but final decoder, seeking, subtitle, and gesture validation must use the physical tablet.
- UI work must follow `AI_DESIGN_GUIDELINES.md`. Keep the interface practical, compact, accessible, and Persian/RTL-ready; use Vazirmatn for subtitles when its font asset is added.

## post-0.0.0 candidates

The initial local-player slice is feature complete enough for a `0.0.0` release candidate. Do not expand its scope by default. After real-tablet use, consider only the following targeted additions if they solve an observed problem:

- subtitle timing offset for out-of-sync external files;
- folder-based browsing when the flat library is insufficient;
- remembered per-video audio and subtitle choices.

Before treating the release candidate as reliable on the Xiaomi Pad 7, validate its screen-awake rule, immersive/system-bar transitions, media-button behavior, and Persian external-subtitle folder matching/rendering.
