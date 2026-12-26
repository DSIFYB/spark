#!/usr/bin/env python3
"""Verify actual Android ELF64 artifacts, API note, ABI, 16 KiB, exports/dependencies.
No devices, no emulation. This is linkage verification rather than ART execution."""
import hashlib
import pathlib
import re
import struct
import subprocess
import sys

root = pathlib.Path(sys.argv[1])
llvm = pathlib.Path(sys.argv[2])
for abi, machine in (("arm64-v8a", 183), ("x86_64", 62)):
    lib = root / abi / "libspark_calculator_jni.so"
    raw = lib.read_bytes()
    assert len(raw) >= 64 and raw[:6] == b"\x7fELF\x02\x01", lib
    header = struct.unpack_from("<16sHHIQQQIHHHHHH", raw)
    assert header[1] == 3 and header[2] == machine, (abi, header[1:3])
    off, entry_size, count = header[5], header[9], header[10]
    assert entry_size == 56 and 3 <= count <= 64
    loads, stack, relro, dynamic, api = 0, False, False, False, None
    for i in range(count):
        typ, flags, offset, vaddr, _, filesz, memsz, align = struct.unpack_from("<IIQQQQQQ", raw, off + i * entry_size)
        if typ == 1:  # PT_LOAD
            loads += 1
            assert align >= 16384 and align & (align-1) == 0
            assert offset % 16384 == vaddr % 16384
            assert filesz <= memsz and offset + filesz <= len(raw)
            assert flags & 3 != 3, "W+X segment"
        elif typ == 0x6474E551:  # PT_GNU_STACK
            stack = True
            assert not flags & 1, "executable stack"
        elif typ == 0x6474E552:
            relro = True
        elif typ == 2:
            dynamic = True
        elif typ == 4:  # PT_NOTE
            pos, stop = offset, offset+filesz
            while pos+12 <= stop:
                namesz, descsz, note_type = struct.unpack_from("<III", raw, pos)
                pos += 12
                name = raw[pos:pos+namesz].rstrip(b"\0")
                pos += (namesz+3)&~3
                desc = raw[pos:pos+descsz]
                pos += (descsz+3)&~3
                if name == b"Android" and note_type == 1 and len(desc) >= 4:
                    api = struct.unpack_from("<I", desc)[0]
    assert loads >= 2 and stack and relro and dynamic and api == 26, (abi, loads, stack, relro, dynamic, api)
    dyn = subprocess.check_output([str(llvm/"llvm-readelf"), "-d", str(lib)], text=True)
    deps = set(re.findall(r"Shared library: \[([^\]]+)\]", dyn))
    assert deps and deps <= {"libc.so","libm.so","liblog.so","libandroid.so","libdl.so"}, deps
    assert "BIND_NOW" in dyn and "SONAME" in dyn and "[libspark_calculator_jni.so]" in dyn
    symbols = subprocess.check_output([str(llvm/"llvm-nm"), "--dynamic", "--defined-only", str(lib)], text=True)
    names = {line.split()[-1] for line in symbols.splitlines() if line.strip()}
    assert names == {"JNI_OnLoad", "Java_dev_lumen_chat_NativeCalculator_nativeEvaluate"}, (abi, names)
    print(f"PASS {abi}: API {api}, ELF64 ET_DYN machine={machine}, 16KiB PT_LOAD, RELRO/NX/BIND_NOW, exactly two JNI exports, Android system deps only; {len(raw)} bytes SHA-256 {hashlib.sha256(raw).hexdigest()}")
