/* Everything at DRAM base (0x80000000), so fesvr never writes to an address
   the SoC doesn't map. Linking with just -Ttext puts a segment below
   0x80000000, which hangs the simulation: the SoC has no error device. */
OUTPUT_ARCH("riscv")
ENTRY(_start)
SECTIONS
{
  . = 0x80000000;
  .text : { *(.text.init) *(.text*) }
  . = ALIGN(0x1000);
  .tohost : { *(.tohost) }
}
