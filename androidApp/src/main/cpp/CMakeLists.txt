cmake_minimum_required(VERSION 3.22.1)
project(aiostreams_exoplayer C)

# ass/ holds libass's public headers, 0.17.4 as libmpv carries it; the library is loaded from libmpv.
add_library(aiostreams_ass SHARED ass_surface.c)
target_compile_options(aiostreams_ass PRIVATE -O3 -Wall)
target_link_libraries(aiostreams_ass PRIVATE android dl log)

# ffmpeg/ holds FFmpeg 8.0's public headers, as libmpv carries it; the libraries are loaded from libmpv's.
add_library(nuvio_swvideo SHARED sw_video.c)
target_include_directories(nuvio_swvideo PRIVATE ffmpeg)
target_compile_options(nuvio_swvideo PRIVATE -O3 -Wall)
target_link_libraries(nuvio_swvideo PRIVATE android dl log)

# ShontiNuvio: the local dub. onnxruntime/ holds the C API header (MIT, version 16 of the API, which newer
# runtimes still serve); the library itself is the one sherpa-onnx already ships.
add_library(shonti_dub SHARED shonti_dub.c)
target_include_directories(shonti_dub PRIVATE onnxruntime)
target_compile_options(shonti_dub PRIVATE -O2 -Wall)
target_link_libraries(shonti_dub PRIVATE dl)
