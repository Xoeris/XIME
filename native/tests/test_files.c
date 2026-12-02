#include <XIME/xime_files.h>

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define CHECK(x) do { if (!(x)) { fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #x); return 1; } } while (0)

static int write_file(const char* path, const unsigned char* data, size_t len) {
    FILE* f = fopen(path, "wb");
    if (!f) return 0;
    size_t wrote = len > 0 ? fwrite(data, 1, len, f) : 0;
    fclose(f);
    return wrote == len;
}

int main(void) {
    xime_file_checksums_result r;

    /* 1. Invalid arguments & unreadable/missing file */
    CHECK(xime_file_checksums(NULL, 0, &r) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_file_checksums("/tmp/xime_no_such_file_999999", 28, &r) == XIME_ERROR_BACKEND);

    /* 2. Known-answer vector: "abc" */
    const char* p_abc = "/tmp/xime_test_abc.bin";
    CHECK(write_file(p_abc, (const unsigned char*)"abc", 3));
    CHECK(xime_file_checksums(p_abc, strlen(p_abc), &r) == XIME_OK);
    CHECK(strcmp(r.md5, "900150983cd24fb0d6963f7d28e17f72") == 0);
    CHECK(strcmp(r.sha1, "a9993e364706816aba3e25717850c26c9cd0d89d") == 0);
    CHECK(strcmp(r.sha256, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad") == 0);
    CHECK(strcmp(r.crc32, "352441c2") == 0);
    remove(p_abc);

    /* 3. Empty file */
    const char* p_empty = "/tmp/xime_test_empty.bin";
    CHECK(write_file(p_empty, NULL, 0));
    CHECK(xime_file_checksums(p_empty, strlen(p_empty), &r) == XIME_OK);
    CHECK(strcmp(r.md5, "d41d8cd98f00b204e9800998ecf8427e") == 0);
    CHECK(strcmp(r.sha1, "da39a3ee5e6b4b0d3255bfef95601890afd80709") == 0);
    CHECK(strcmp(r.sha256, "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855") == 0);
    CHECK(strcmp(r.crc32, "00000000") == 0);
    remove(p_empty);

    /* 4. Multi-buffer file (> 64 KiB): 200 KiB of 'A' + split & merge round-trip */
    const char* p_big = "/tmp/xime_test_big.bin";
    size_t big_len = 200 * 1024;
    unsigned char* big = (unsigned char*)malloc(big_len);
    CHECK(big != NULL);
    for (size_t i = 0; i < big_len; ++i) big[i] = (unsigned char)((i * 31 + 7) & 0xFF);
    CHECK(write_file(p_big, big, big_len));
    free(big);
    xime_file_checksums_result orig;
    CHECK(xime_file_checksums(p_big, strlen(p_big), &orig) == XIME_OK);
    CHECK(strlen(orig.md5) == 32 && strlen(orig.sha1) == 40 && strlen(orig.sha256) == 64 && strlen(orig.crc32) == 8);

    const char* split_dir = "/tmp/xime_test_split_dir";
    int32_t parts = 0;
    CHECK(xime_file_split(p_big, strlen(p_big), 0, split_dir, strlen(split_dir), &parts) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_file_split(p_big, strlen(p_big), 70000, split_dir, strlen(split_dir), &parts) == XIME_OK);
    CHECK(parts == 3);

    const char* p_first = "/tmp/xime_test_split_dir/xime_test_big.bin.001";
    const char* p_second = "/tmp/xime_test_split_dir/xime_test_big.bin.002";
    const char* p_third = "/tmp/xime_test_split_dir/xime_test_big.bin.003";
    const char* p_merged = "/tmp/xime_test_merged.bin";
    CHECK(xime_file_merge(p_first, strlen(p_first), p_merged, strlen(p_merged)) == XIME_OK);
    CHECK(xime_file_checksums(p_merged, strlen(p_merged), &r) == XIME_OK);
    CHECK(strcmp(r.sha256, orig.sha256) == 0 && strcmp(r.crc32, orig.crc32) == 0);
    remove(p_merged);

    /* Missing middle part (.002) must fail and remove partial output */
    remove(p_second);
    CHECK(xime_file_merge(p_first, strlen(p_first), p_merged, strlen(p_merged)) == XIME_ERROR_BACKEND);
    FILE* should_not_exist = fopen(p_merged, "rb");
    CHECK(should_not_exist == NULL);

    /* 5. List export */
    const char* list_out = "/tmp/xime_test_list.tsv";
    const char* list_paths[1] = { split_dir };
    size_t list_lens[1] = { strlen(split_dir) };
    int32_t exported = 0;
    CHECK(xime_file_export_list(list_paths, list_lens, 1, list_out, strlen(list_out), &exported) == XIME_OK);
    CHECK(exported == 3); /* split_dir + .001 + .003 */
    remove(list_out);

    /* 6. Encrypt & decrypt round-trip + wrong password + tamper detection */
    const char* p_enc = "/tmp/xime_test_big.bin.xenc";
    const char* p_dec = "/tmp/xime_test_big.dec";
    const char* pass = "xime-secret-pass";
    const char* bad = "wrong-pass";
    CHECK(xime_file_encrypt(p_big, strlen(p_big), p_enc, strlen(p_enc), pass, strlen(pass)) == XIME_OK);
    CHECK(xime_file_decrypt(p_enc, strlen(p_enc), p_dec, strlen(p_dec), pass, strlen(pass)) == XIME_OK);
    CHECK(xime_file_checksums(p_dec, strlen(p_dec), &r) == XIME_OK);
    CHECK(strcmp(r.sha256, orig.sha256) == 0);
    remove(p_dec);

    /* Wrong password must fail cleanly and leave no output */
    CHECK(xime_file_decrypt(p_enc, strlen(p_enc), p_dec, strlen(p_dec), bad, strlen(bad)) == XIME_ERROR_BACKEND);
    CHECK(fopen(p_dec, "rb") == NULL);

    /* Tampered ciphertext byte must fail GCM tag verification */
    FILE* tf = fopen(p_enc, "r+b");
    CHECK(tf != NULL);
    fseek(tf, 30, SEEK_SET);
    int b = fgetc(tf);
    fseek(tf, 30, SEEK_SET);
    fputc(b ^ 0xFF, tf);
    fclose(tf);
    CHECK(xime_file_decrypt(p_enc, strlen(p_enc), p_dec, strlen(p_dec), pass, strlen(pass)) == XIME_ERROR_BACKEND);
    CHECK(fopen(p_dec, "rb") == NULL);
    remove(p_enc);

    remove(p_first);
    remove(p_third);
    remove(split_dir);
    remove(p_big);

    puts("files C ABI ok");
    return 0;
}
