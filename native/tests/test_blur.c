/* The blur against its definition: per pass, floor of the triangular-weighted mean with clamped edges. */
#include <XIME/xime_blur.h>

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define CHECK(x)                                              \
    do {                                                      \
        if (!(x)) {                                           \
            fprintf(stderr, "line %d: %s\n", __LINE__, #x);   \
            exit(1);                                          \
        }                                                     \
    } while (0)

static int clamp(int v, int top) { return v < 0 ? 0 : v > top ? top : v; }

static void naive(unsigned char* image, int w, int h, int r) {
    unsigned char* half = malloc((size_t)w * h * 4);
    unsigned long long const d = (unsigned long long)(r + 1) * (r + 1);
    for (int vertical = 0; vertical < 2; ++vertical) {
        unsigned char const* from = vertical ? half : image;
        unsigned char* to = vertical ? image : half;
        for (int y = 0; y < h; ++y)
            for (int x = 0; x < w; ++x)
                for (int c = 0; c < 3; ++c) {
                    unsigned long long sum = 0;
                    for (int i = -r; i <= r; ++i) {
                        int const u = vertical ? x : clamp(x + i, w - 1);
                        int const v = vertical ? clamp(y + i, h - 1) : y;
                        sum += (unsigned long long)(r + 1 - abs(i)) * from[(v * w + u) * 4 + c];
                    }
                    to[(y * w + x) * 4 + c] = (unsigned char)(sum / d);
                }
    }
    free(half);
}

int main(void) {
    srand(7);
    for (int run = 0; run < 1500; ++run) {
        int const w = 1 + rand() % 40, h = 1 + rand() % 40;
        int const r = run % 50 == 0 ? XIME_BLUR_MAX_RADIUS : 1 + rand() % 30;
        int const flat = rand() % 8 == 0; /* extremes reach the largest sums */
        size_t const size = (size_t)w * h * 4, stride = (size_t)w * 4 + (rand() % 3) * 4;
        unsigned char* expected = malloc(size);
        unsigned char* actual = malloc(stride * h);
        memset(actual, 0xAB, stride * h);
        for (size_t i = 0; i < size; ++i) expected[i] = i % 4 == 3 || flat ? 255 : (unsigned char)rand();
        for (int y = 0; y < h; ++y) memcpy(actual + y * stride, expected + (size_t)y * w * 4, (size_t)w * 4);
        uint64_t first = 0, second = 0;
        CHECK(xime_blur_rgba8888(actual, w, h, stride, r, 1, &first) == XIME_OK);
        naive(expected, w, h, r);
        for (int y = 0; y < h; ++y) {
            CHECK(memcmp(actual + y * stride, expected + (size_t)y * w * 4, (size_t)w * 4) == 0);
            for (size_t i = (size_t)w * 4; i < stride; ++i) CHECK(actual[y * stride + i] == 0xAB);
        }
        CHECK(xime_blur_rgba8888(actual, w, h, stride, 1, 1, &second) == XIME_OK);
        free(actual);
        free(expected);
    }
    { /* shrunk: a flat image stays flat, sizes smaller than the factor work, and the hash follows the input */
        unsigned char image[9 * 7 * 4];
        uint64_t a = 0, b = 0, c = 0;
        for (int scale = 2; scale <= 12; ++scale) {
            for (int i = 0; i < 9 * 7 * 4; ++i) image[i] = i % 4 == 3 ? 255 : 90;
            CHECK(xime_blur_rgba8888(image, 9, 7, 36, 4, scale, &a) == XIME_OK);
            for (int i = 0; i < 9 * 7 * 4; ++i) CHECK(image[i] == (i % 4 == 3 ? 255 : 90));
        }
        CHECK(xime_blur_rgba8888(image, 9, 7, 36, 4, 1, &b) == XIME_OK && a == b);
        image[100] ^= 1;
        CHECK(xime_blur_rgba8888(image, 9, 7, 36, 4, 1, &c) == XIME_OK && c != b);
    }
    { /* alpha is kept, and colour never exceeds it */
        unsigned char image[16 * 16 * 4];
        for (int i = 0; i < 16 * 16; ++i) {
            unsigned char const alpha = (unsigned char)(i * 7);
            for (int k = 0; k < 3; ++k) image[i * 4 + k] = (unsigned char)(alpha / (k + 1));
            image[i * 4 + 3] = alpha;
        }
        CHECK(xime_blur_rgba8888(image, 16, 16, 64, 5, 2, NULL) == XIME_OK);
        for (int i = 0; i < 16 * 16; ++i) {
            CHECK(image[i * 4 + 3] == (unsigned char)(i * 7));
            for (int k = 0; k < 3; ++k) CHECK(image[i * 4 + k] <= image[i * 4 + 3]);
        }
    }
    {
        unsigned char one[4] = {1, 2, 3, 255};
        CHECK(xime_blur_rgba8888(NULL, 1, 1, 4, 1, 1, NULL) == XIME_ERROR_INVALID_ARGUMENT);
        CHECK(xime_blur_rgba8888(one, 0, 1, 4, 1, 1, NULL) == XIME_ERROR_INVALID_ARGUMENT);
        CHECK(xime_blur_rgba8888(one, 1, 1, 3, 1, 1, NULL) == XIME_ERROR_INVALID_ARGUMENT);
        CHECK(xime_blur_rgba8888(one, 1, 1, 4, 0, 1, NULL) == XIME_ERROR_INVALID_ARGUMENT);
        CHECK(xime_blur_rgba8888(one, 1, 1, 4, XIME_BLUR_MAX_RADIUS + 1, 1, NULL) == XIME_ERROR_INVALID_ARGUMENT);
        CHECK(xime_blur_rgba8888(one, 1, 1, 4, 3, 1, NULL) == XIME_OK && one[0] == 1 && one[3] == 255);
    }
    puts("blur ok");
    return 0;
}
