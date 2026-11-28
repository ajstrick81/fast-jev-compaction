import struct, sys, json
out, names_file = sys.argv[1], sys.argv[2]
names = [l.strip() for l in open(names_file) if l.strip()]
# string tables
strtab = b"\0"; offs = {}
for n in names:
    offs[n] = len(strtab); strtab += n.encode() + b"\0"
shstr = b"\0.text\0.strtab\0.symtab\0.shstrtab\0.dynsym\0.dynstr\0"
def sidx(s): return shstr.index(s.encode())
text = b"\xc0\x03\x5f\xd6" * 64  # ret
# symbols: value = 0x100000 + i*0x10, FUNC GLOBAL
syms = b"\0" * 24
mapping = {}
for i, n in enumerate(names):
    val = 0x100000 + i * 0x10
    mapping[hex(val)] = n
    syms += struct.pack("<IBBHQQ", offs[n], 0x12, 0, 1, val, 4)
layout = 0x40 + 56  # ehdr + 1 phdr
o_text = 0x1000; o_strtab = o_text + len(text); o_symtab = (o_strtab + len(strtab) + 7) & ~7
o_shstr = o_symtab + len(syms); o_sh = (o_shstr + len(shstr) + 7) & ~7
shnum = 7
ehdr = b"\x7fELF" + bytes([2,1,1,0]) + b"\0"*8 + struct.pack("<HHIQQQIHHHHHH", 3, 0xb7, 1, 0x1000, 0x40, o_sh, 0, 64, 56, 1, 64, shnum, 4)
phdr = struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, o_sh, o_sh, 0x1000)
def sh(name, typ, flags, addr, off, size, link, info, align, ent):
    return struct.pack("<IIQQQQIIQQ", name, typ, flags, addr, off, size, link, info, align, ent)
shdrs = sh(0,0,0,0,0,0,0,0,0,0)
shdrs += sh(sidx(".text"), 1, 6, o_text, o_text, len(text), 0, 0, 4, 0)
shdrs += sh(sidx(".strtab"), 3, 0, 0, o_strtab, len(strtab), 0, 0, 1, 0)
shdrs += sh(sidx(".symtab"), 2, 0, 0, o_symtab, len(syms), 2, 1, 8, 24)
shdrs += sh(sidx(".shstrtab"), 3, 0, 0, o_shstr, len(shstr), 0, 0, 1, 0)
shdrs += sh(sidx(".dynsym"), 11, 2, o_symtab, o_symtab, len(syms), 6, 1, 8, 24)
shdrs += sh(sidx(".dynstr"), 3, 2, o_strtab, o_strtab, len(strtab), 0, 0, 1, 0)
img = bytearray(o_sh + len(shdrs))
img[0:64] = ehdr; img[64:64+56] = phdr
img[o_text:o_text+len(text)] = text; img[o_strtab:o_strtab+len(strtab)] = strtab
img[o_symtab:o_symtab+len(syms)] = syms; img[o_shstr:o_shstr+len(shstr)] = shstr
img[o_sh:o_sh+len(shdrs)] = shdrs
img += b"\0" * ((-len(img)) % 0x1000)
open(out, "wb").write(img)
json.dump(mapping, open(out + ".map.json", "w"))
print("wrote", out, len(img), "bytes,", len(names), "symbols")
