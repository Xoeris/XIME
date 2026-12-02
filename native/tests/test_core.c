#include <XIME/xime.h>

#include <stdio.h>
#include <string.h>

#define CHECK(x) do { if (!(x)) { fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #x); return 1; } } while (0)

int main(void) {
    xime_context* context = NULL;
    CHECK(xime_abi_version() == XIME_ABI_VERSION);
    CHECK(strcmp(xime_version_string(), "0.2.0") == 0);
    CHECK(xime_context_create(XIME_ABI_VERSION, NULL) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_context_create((XIME_ABI_VERSION_MAJOR + 1u) << 16, &context) == XIME_ERROR_ABI_MISMATCH);
    CHECK(context == NULL);
    CHECK(xime_context_create(XIME_ABI_VERSION + 1u, &context) == XIME_ERROR_ABI_MISMATCH);
    CHECK(xime_context_create(XIME_ABI_VERSION, &context) == XIME_OK);
    CHECK(context != NULL);
    xime_context_destroy(context);
    xime_context_destroy(NULL);
    CHECK(strcmp(xime_status_string(XIME_ERROR_OUT_OF_MEMORY), "out of memory") == 0);
    CHECK(strcmp(xime_status_string(XIME_ERROR_NOT_READY), "not ready") == 0);
    /* A caller built for 0.1 still works. */
    CHECK(xime_context_create(1u, &context) == XIME_OK);
    xime_context_destroy(context);
    CHECK(strcmp(xime_status_string(999), "unknown status") == 0);
    puts("core ABI ok");
    return 0;
}
