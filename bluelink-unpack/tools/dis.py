import sys
from capstone import Cs, CS_ARCH_ARM64, CS_MODE_ARM
f, start, end = sys.argv[1], int(sys.argv[2],16), int(sys.argv[3],16)
b = open(f,'rb').read()
md = Cs(CS_ARCH_ARM64, CS_MODE_ARM)
for i in md.disasm(b[start:end], start):
    print(f"{i.address:8x}: {i.mnemonic:8s} {i.op_str}")
