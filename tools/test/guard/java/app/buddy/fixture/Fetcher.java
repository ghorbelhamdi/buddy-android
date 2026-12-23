package app.buddy.fixture;

/** Holds the addresses of the engines Buddy Code must not download, beside pages of the same projects it may name. */
final class Fetcher {
    private Fetcher() {
    }

    static String[] engines() {
        return new String[]{"https://github.com/ggml-org/llama.cpp/releases/download/b1/x.tar.gz",
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/v1/x.tar.bz2"};
    }

    static String page() {
        return "https://github.com/ggml-org/llama.cpp";
    }
}
