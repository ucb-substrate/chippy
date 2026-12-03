# Parallel Simulation Example

Owner: Henry · Branch: `feat/parallel-sim` · See `project.md` §3.

Runs a sweep: many simulations in parallel, one per (design, binary) pair, using the same Rocket
SoC as `examples/rocket-config` with different cache hierarchies. It collects pass/fail, cycle
counts and wall time into one table.

```scala
import examples.parallelsim._

val designs = Seq(
  DesignPoint("baseline", CacheParams()),                       // 32 KiB 8-way L1s, 512 KiB L2
  DesignPoint("small-l1", CacheParams(l1iWays = 2, l1dWays = 2)), // 8 KiB L1s
)
val binaries = Seq(os.pwd / "hello.riscv", os.pwd / "hello0.riscv")

val results: Seq[RunResult] = Sweep.run(
  designs,
  binaries,
  SweepOptions(outDir = os.pwd / "build" / "my-sweep", runParallelism = 8),
)
```

## How it works

Every design is **elaborated and compiled once**. The binary is not baked into the RTL:
the harness's `SimTSI` always loads `program.riscv` from the simulator's working directory.
Each simulation gets its own run directory with `program.riscv` linked to its binary, and runs
the design's shared simulator from there. Nothing is shared between concurrent runs.

```
<outDir>/
  designs/<design>/rtl/          elaborated Verilog + C++
  designs/<design>/sim/          build.sh, build.log, simulation (the compiled simulator)
  runs/<design>__<binary>/       program.riscv -> <binary>, simulation.log
  results.csv, results.json
```

- **Elaboration** runs one design at a time, because Chisel elaboration isn't guaranteed to be
  thread-safe.
- **Compiles** run `buildParallelism` at a time. A Verilator build of this SoC needs a few GB of
  RAM, so keep this small.
- **Simulations** run `runParallelism` at a time. A design's runs start as soon as its own
  compile finishes.
- **Failures** (build failures, failing runs, timeouts) are recorded in the table and the rest
  of the sweep continues.

### Results

`results.csv` and `results.json` have one row per run:

| column | meaning |
| --- | --- |
| `design` | design point name |
| `l1i_sets`, `l1i_ways`, `l1i_kb`, `l1d_*`, `l2_kb`, `l2_ways` | the design's caches |
| `binary` | program name |
| `status` | `passed`, `failed`, `timeout` or `build_failed` |
| `cycles` | SoC cycles (500 MHz) from reset release to the program's exit, **including loading the binary**; empty unless passed |
| `build_seconds` | time to elaborate and compile the design |
| `wall_seconds` | time the simulation took |
| `log` | the run's `simulation.log` (or the design's `build.log`) |

`results.json` also records the backend, the parallelism settings and the sweep's total wall time.

### Cache parameters

`CacheParams(l1iSets, l1iWays, l1dSets, l1dWays, l2KB, l2Ways)`. Each L1 is `sets × ways × 64 B`,
and `sets ≤ 64` (Rocket's L1s are virtually indexed). The L2 has 4 banks, each needing a
power-of-two number of sets. Invalid combinations are rejected when the `CacheParams` is
constructed.

## Running the example

The example sweep is `ExampleSweep`: four designs (`baseline`, `small-l1`, `tiny`, `big-l2`)
run against `hello`, `hello0` and `hello1` from `examples/software`.

### Prerequisites

- Chippy published locally, from the repo root (until the current version is on Maven Central):
  `git submodule update --init --recursive && ./mill __.publishLocal`
- `dtc` (device tree compiler) on `PATH`.
- A simulator: **Verilator ≥ 5** (default), or **VCS** (`PARSIM_BACKEND=vcs`).
- `$RISCV` pointing at a [spike](https://github.com/riscv-software-src/riscv-isa-sim) install
  (`$RISCV/include/fesvr`, `$RISCV/lib/libfesvr.*`, `libriscv.*`).
- The binaries: `make -C examples/software`. This needs `riscv64-unknown-elf-gcc` **with
  [libgloss-htif](https://github.com/ucb-bar/libgloss-htif)** installed into the toolchain (the
  programs link with `htif_nano.specs`), plus riscv-pk's headers (`riscv-pk/encoding.h`).
  Chipyard's toolchain has both; the Homebrew `riscv-software-src/riscv` toolchain has neither.

On macOS with Homebrew: `brew install verilator dtc`, then
`brew tap riscv-software-src/riscv && brew install riscv-isa-sim riscv-gnu-toolchain riscv-pk`,
and `export RISCV=$(brew --prefix riscv-isa-sim)`.

### Smoke test without libgloss-htif

`software/` has two programs that need only a bare RISC-V GCC: `exit0.riscv` passes and
`exit3.riscv` fails with exit code 3. Use them to check the sweep works end to end:

```bash
make -C examples/parallel-sim/software
PARSIM_BINARIES="$PWD/examples/parallel-sim/software/exit0.riscv" \
  ./mill examples.parallel-sim.test -z "should sweep"
```

### Commands

From the repo root:

```bash
# Elaborate every design point (needs only dtc)
./mill examples.parallel-sim.test -z "should generate valid System Verilog"

# Run the whole sweep
./mill examples.parallel-sim.test -z "should sweep"
```

Environment knobs for the sweep test:

| variable | default | meaning |
| --- | --- | --- |
| `PARSIM_BACKEND` | `verilator` | `verilator` or `vcs` |
| `PARSIM_BUILD_JOBS` | cores / 4 | designs compiled at once |
| `PARSIM_RUN_JOBS` | cores / 2 | simulations run at once |
| `PARSIM_VERILATOR_JOBS` | 4 | C++ compile jobs per Verilator build |
| `PARSIM_BINARIES` | hello, hello0, hello1 | comma-separated absolute paths of binaries to run instead |
| `PARSIM_DESIGNS` | all | comma-separated design names to run |
| `PARSIM_PLUSARGS` | none | extra plusargs for every simulation, e.g. `+heartbeat=100000` |
| `PARSIM_FAST` | off | `1` preloads the binary with `+loadmem` instead of loading it over TSI |
| `PARSIM_OUT_DIR` | see below | directory the sweeps are written under |

Output goes to `examples/parallel-sim/build/sweeps/<timestamp>/`. GNU make, which Verilator
uses, can't build in a directory whose path contains a space. So if the checkout's path has
one, the output goes to `~/.cache/chippy-parallel-sim/sweeps/<timestamp>/` instead, and
`Sweep.run` rejects an `outDir` that contains whitespace.

## Notes

- **Verilator needs its own `SimTSI`.** chippy's `SimTSI.cc` reads the Verilog `string argv[]`
  parameter as `char*`, which only VCS passes. Verilator passes `std::string`, so it segfaults in
  `tsi_init` before the first `$display`. `ProgramSimTSI` builds the argv in C++ instead
  (`resources/csrc/ProgramSimTSI.cc`), which also lets one compiled simulator run any binary.
- **The verification layer is off by default** (`SweepOptions.assertions`). It's turned on or off
  by including `rtl/verification/` and `layers-*.sv` in the build, not by
  `+define+layer$Verification...`. The scripts this flow is copied from pass those defines in
  unquoted bash, which expands them to `+define+layer`. With the layer on, the TileLink monitor
  on testchipip's TSI RAM buffer fires (`'A' channel carries PutPartial type which is
  unexpected`) as soon as a binary loads. That's an upstream issue to look at separately. The
  harness's own failure check (`*** FAILED ***` on a nonzero exit) lives in the test driver, so
  it doesn't depend on the layer.
- **Verilator gets `--timescale 1ns/10ps`**, matching VCS's `-timescale=1ns/10ps`. Without it the
  test driver's delays run in a different time unit.
- **A binary must only load into memory the SoC maps** (DRAM at `0x80000000`, scratchpads).
  There is no error device, so a load to an unmapped address hangs the simulation instead of
  failing. Linking with just `-Ttext` can produce such a segment; see `software/link.ld`.
- `+heartbeat=N` (through `PARSIM_PLUSARGS` or `SweepOptions.plusArgs`) prints the cycle count
  every N cycles, to check a long run is making progress.

## Files

- `src/RocketChip.scala`: the `rocket-config` SoC, with `RocketChipConfig` taking a `CacheParams`.
- `src/SweepHarness.scala`: simulation harness: `SimTop`, `ProgramSimTSI` (loads
  `program.riscv`), and a test driver that prints the cycle count and checks the exit code.
- `resources/vsrc/ProgramSimTSI.sv`, `resources/csrc/ProgramSimTSI.cc`: the Verilog and DPI C++
  for `ProgramSimTSI`.
- `src/Design.scala`: `CacheParams` and `DesignPoint`.
- `src/Sweep.scala`: `Sweep.run`, the per-backend build scripts, and the results writers.
- `src/ExampleSweep.scala`: the four example designs.
- `test/src/ParallelSimSpec.scala`: the elaboration test and the example sweep.
- `software/`: smoke-test programs (`exit0`, `exit3`) that need no libgloss-htif.

The sweep code lives here for now because examples build against the published `chippy`
artifact. Once it settles, the generic parts (`Sweep`, `Backend`, `SweepOptions`) move to
`chippy/src/sweep/`.
