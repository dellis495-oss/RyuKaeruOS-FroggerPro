// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The web engine asks Android directly for the phone's time zone and passes it on to pages. Here its
// question, and only this one, gets the answer UTC. Changes nothing outside this process.
#include <dlfcn.h>
#include <elf.h>
#include <jni.h>
#include <link.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/system_properties.h>
#include <unistd.h>

#define ZONE "persist.sys.timezone"
typedef void (*reader)(void *, const char *, const char *, uint32_t);
static const char marker; // stands for "the time zone" between find and read

static int get(const char *name, char *value) {
    if (name && !strcmp(name, ZONE)) { strcpy(value, "UTC"); return 3; }
    return __system_property_get(name, value);
}
static const prop_info *find(const char *name) {
    return name && !strcmp(name, ZONE) ? (const prop_info *)&marker : __system_property_find(name);
}
static void read_it(const prop_info *info, reader use, void *cookie) {
    if (info == (const prop_info *)&marker) use(cookie, ZONE, "UTC", 2);
    else __system_property_read_callback(info, use, cookie);
}

static int replace(void **slot, void *with) {
    long size = sysconf(_SC_PAGESIZE);
    void *page = (void *)((uintptr_t)slot & ~(uintptr_t)(size - 1));
    if (*slot == with) return 1;
    if (mprotect(page, size, PROT_READ | PROT_WRITE)) return 0;
    *slot = with;
    mprotect(page, size, PROT_READ);
    return 1;
}

static int visit(struct dl_phdr_info *lib, size_t size __unused, void *count) {
    if (!lib->dlpi_name || (!strstr(lib->dlpi_name, "webviewchromium") && !strstr(lib->dlpi_name, "monochrome"))) return 0;
    const ElfW(Dyn) *d = NULL;
    for (int i = 0; i < lib->dlpi_phnum; i++)
        if (lib->dlpi_phdr[i].p_type == PT_DYNAMIC) d = (const ElfW(Dyn) *)(lib->dlpi_addr + lib->dlpi_phdr[i].p_vaddr);
    const ElfW(Rela) *calls = NULL; const ElfW(Sym) *symbols = NULL; const char *names = NULL; size_t n = 0;
    for (; d && d->d_tag != DT_NULL; d++) {
        if (d->d_tag == DT_JMPREL) calls = (const ElfW(Rela) *)(lib->dlpi_addr + d->d_un.d_ptr);
        if (d->d_tag == DT_PLTRELSZ) n = d->d_un.d_val / sizeof(ElfW(Rela));
        if (d->d_tag == DT_SYMTAB) symbols = (const ElfW(Sym) *)(lib->dlpi_addr + d->d_un.d_ptr);
        if (d->d_tag == DT_STRTAB) names = (const char *)(lib->dlpi_addr + d->d_un.d_ptr);
    }
    if (!calls || !symbols || !names) return 0;
    for (size_t i = 0; i < n; i++) {
        const char *name = names + symbols[ELF64_R_SYM(calls[i].r_info)].st_name;
        void *with = !strcmp(name, "__system_property_get") ? (void *)get : !strcmp(name, "__system_property_find") ? (void *)find
            : !strcmp(name, "__system_property_read_callback") ? (void *)read_it : NULL;
        if (with) *(int *)count += replace((void **)(lib->dlpi_addr + calls[i].r_offset), with);
    }
    return 0;
}

/** How many of the engine's questions are answered here now. The engine has to be loaded. */
JNIEXPORT jint JNICALL
Java_org_froggerpro_browser_OnlyTcp_utc(JNIEnv *env __unused, jclass type __unused) {
    int count = 0;
    dl_iterate_phdr(visit, &count);
    return count;
}
