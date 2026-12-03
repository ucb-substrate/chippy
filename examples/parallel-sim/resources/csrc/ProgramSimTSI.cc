// DPI side of ProgramSimTSI.sv. Like chippy's SimTSI.cc, but the arguments
// handed to fesvr are fixed here: the binary is always "program.riscv" in the
// simulator's working directory (the sweep links it to the binary to run),
// plus "+loadmem=program.riscv" when the harness preloads memory.
#include <vpi_user.h>
#include <svdpi.h>
#include <map>
#include "testchip_tsi.h"

static int parsim_next_id = 0;
static std::map<int, testchip_tsi_t*> parsim_tsis;

extern "C" int parsim_tsi_init(unsigned char fast)
{
    static char prog[] = "simulation";
    static char loadmem[] = "+loadmem=program.riscv";
    static char binary[] = "program.riscv";
    char* argv[4];
    int argc = 0;
    // fesvr takes the first argument that isn't an option as the program, so
    // the binary has to come before +loadmem (the order chippy's SimTSI uses).
    argv[argc++] = prog;
    argv[argc++] = binary;
    if (fast) argv[argc++] = loadmem;
    argv[argc] = NULL;

    int id = parsim_next_id++;
    parsim_tsis[id] = new testchip_tsi_t(argc, argv, fast);
    return id;
}

extern "C" int parsim_tsi_tick(
                        int id,
                        unsigned char out_valid,
                        unsigned char *out_ready,
                        int out_bits,

                        unsigned char *in_valid,
                        unsigned char in_ready,
                        int *in_bits)
{
    testchip_tsi_t* tsi = parsim_tsis[id];

    tsi->tick(out_valid, out_bits, in_ready);
    tsi->switch_to_host();

    *in_valid = tsi->in_valid();
    *in_bits = tsi->in_bits();
    *out_ready = tsi->out_ready();

    return tsi->done() ? (tsi->exit_code() << 1 | 1) : 0;
}
