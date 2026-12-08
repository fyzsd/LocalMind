// 主机侧冒烟测试：用与 Android 完全相同的 lmcore 代码跑一次真实推理。
// 用途是在没有真机的情况下验证 chat template / tokenize / decode / 采样 / UTF-8 缓冲。
// 用法：host_smoke <model.gguf> "<prompt>"
#include <cstdio>
#include <string>

#include "llama_core.h"

int main(int argc, char ** argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: %s <model.gguf> \"<prompt>\"\n", argv[0]);
        return 1;
    }

    auto * s = lmcore::load(argv[1], 2048, 4);
    if (!s) {
        fprintf(stderr, "FAIL: load\n");
        return 2;
    }
    printf("INFO: %s\n", lmcore::info(s).c_str());
    fflush(stdout);

    lmcore::GenParams params;
    params.max_tokens = 256;
    params.top_k = 40;
    params.top_p = 0.95f;
    params.temperature = 0.7f;

    std::string out;
    int pieces = 0;
    const bool ok = lmcore::generate(s, argv[2], params, [&](const std::string & p) {
        out += p;
        pieces++;
        printf("%s", p.c_str());
        fflush(stdout);
    });

    printf("\n---\nOK=%d pieces=%d bytes=%zu\n\n=== native log (tail) ===\n%s\n", (int) ok,
           pieces, out.size(), lmcore::dump_log().c_str());
    lmcore::release(s);
    return ok ? 0 : 3;
}
