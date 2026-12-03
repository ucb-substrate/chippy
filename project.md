# Chippy: An SoC Design Framework for Integrating Cores, Accelerators, and Other Peripherals

- **Group:** Henry Bonomolo (hbono@berkeley.edu) & Evan Johnson (evan.johnson@berkeley.edu)
- **Mentor:** Rohan Kumar (rohankumar@berkeley.edu)
- **Course:** EECS 144

---

## 1. Goals

Chipyard is the standard flow for Berkeley RISC-V chips, but it is difficult and slow to set up for
smaller projects. Chippy is the lighter, more modular alternative. We want to expand Chippy's
capabilities so it supports more complex simulations, FPGA integration and easier reuse in small
projects: running simulations in parallel, simulating multi-chiplet systems, and moving toward FPGA
emulation, with an example project showing each new capability.

## 2. Proposed approach

We will add three components to Chippy:

1. **Parallel simulation.** Scala functions in Chippy that launch many simulations at once with
   different parameters (for example, cache sizes), run them across multiple workloads, and collect
   the performance results for comparison.
2. **Multi-chiplet simulation.** Extend the simulation setup so each chiplet runs its own binary.
   Start with 2 chiplets, then scale to larger networks. Then connect it to the parallel simulation
   tooling to compare chiplet designs.
3. **FPGA emulation.** Port a chiplet design to an FPGA, then work toward addressing multiple chiplets
   on a single FPGA and emulating UCIe links.

Tools: Chippy, Chipyard, Chisel/Scala, Verilator (and VCS, which the existing example tests use), and
FPGA tools such as Vivado. We check progress by comparing Chippy results against Chipyard and by
adding an example project for each feature. We meet with our mentor regularly to adjust scope.

## 3. Current work plan (who does what)

Multi-chiplet simulation (component 2) is **deferred** until parallel simulation and the first FPGA
port are done. Benchmarking is **Part 2** of each workstream and starts only once Part 1 is working.

| Workstream | Owner | Branch | Directories owned |
| --- | --- | --- | --- |
| Parallel simulation | Henry | `feat/parallel-sim` | `chippy/src/sweep/`, `examples/parallel-sim/` |
| FPGA emulation | Evan | `feat/fpga` | `examples/fpga/` (and `chippy/src/fpga/` if shared FPGA code is needed) |
| Multi-chiplet simulation | both, later | not started | not started |

### Rules so the two workstreams don't collide

- Each person works **only on their own branch** and merges to `main` through a pull request.
  Nobody commits straight to `main`.
- Each person edits **only the directories they own** (table above). Existing shared files
  (`build.mill`, `examples/rocket-config/`, `examples/software/`, `chippy/src/*.scala`,
  `.github/`) are read-only unless the other person agrees first. If a shared change is unavoidable,
  keep it small, put it in its own commit, and say so in the PR description.
- Copy what you need from `examples/rocket-config` into your own directory instead of editing it.
- Rebase on `main` often (`git fetch origin && git rebase origin/main`).
- Generated output (`build/`, `out/`, sim logs, bitstreams) never gets committed.

### Parallel simulation (Henry): `feat/parallel-sim`

**Part 1: build it.**
- A Scala API (in `chippy/src/sweep/` or `examples/parallel-sim/`) that takes a list of design
  points (a config plus its parameters, such as L1 D$/I$ sets and ways or L2 size) and a list of
  RISC-V binaries, and runs every (config, binary) pair as an independent simulation, N at a time.
- Each run gets its own work directory, so nothing is shared between concurrent runs.
- Each run reports pass/fail, cycle count, wall-clock time and its log path, collected into one
  results table (CSV/JSON).
- Elaborated RTL is reused across binaries for the same config, so each design is compiled once.
- Supports Verilator so it runs without a VCS license, and VCS where it is available.
- `examples/parallel-sim/` is a worked example: a sweep of about 4–10 cache configs on the existing
  `examples/software` programs, with a README.

**Part 2: benchmark.** Build riscv-tests and Embench binaries for the example's SoC. Run the full
cache sweep over them. Produce a results table and plots (cycles or IPC against cache size per
benchmark). Measure the parallel speedup (wall-clock time against concurrency level). Where
possible, cross-check one design point against Chipyard.

### FPGA emulation (Evan): `feat/fpga`

**Part 1: build it.**
- Pick the board and Vivado version and record them in `examples/fpga/README.md`.
- An FPGA top in `examples/fpga/` that wraps a Chippy SoC (start from the `rocket-config` Rocket
  SoC): board clock in through an MMCM/PLL, reset, UART to the board's USB-UART, and an
  FPGA-friendly memory such as BRAM or the board's DDR.
- Scala/Mill tasks or scripts that emit the Verilog and drive Vivado (TCL) through synthesis, place
  and route, and bitstream generation, all reproducibly from the command line.
- Load the bitstream and run `hello.riscv` on the board, with output over UART.
- Document every step in the README.

**Part 2: benchmark.** Run riscv-tests and Embench on the FPGA. Record the achieved clock, resource
utilization (LUT/FF/BRAM/DSP) and runtime, and compare those to the same binaries in RTL simulation
(cycle counts should match or be explainable). Start scoping multiple chiplets on one FPGA and
emulating UCIe links.

## 4. Schedule (tentative)

| Dates | Plan |
| --- | --- |
| Nov 8 – Nov 15 | Set up Chippy and get a basic simulation running. |
| Nov 16 – Nov 22 | Build parallel simulation with different cache parameters. |
| Nov 23 – Nov 29 | Run the sweep across benchmarks and compare results. |
| Nov 30 – Dec 5 | Parallel sim Part 1 (Henry) and FPGA Part 1 (Evan), in parallel. |
| Dec 6 – Dec 11 | Part 2 benchmarks, example projects, slides. Final presentation. |
| After | Multi-chiplet simulation (a different binary per chiplet), then integration with the sweep tooling. |

## 5. Resources / literature survey

**Papers and specs**
- Amid et al., "Chipyard: Integrated Design, Simulation, and Implementation Framework for Custom SoCs," IEEE Micro, 2020.
- Bachrach et al., "Chisel: Constructing Hardware in a Scala Embedded Language," DAC, 2012.
- Asanović et al., "The Rocket Chip Generator," UC Berkeley Tech Report EECS-2016-17.
- Karandikar et al., "FireSim: FPGA-Accelerated Cycle-Exact Scale-Out System Simulation in the Public Cloud," ISCA, 2018.
- UCIe (Universal Chiplet Interconnect Express) specification.

**Tools and codebases**
- Chipyard, Chippy, and Iris (the chiplet system built on Chippy).
- Chisel, Verilator, VCS, and Vivado for FPGA builds.
- CHIA (Chipyard Intelligent Agents) for the agentic AI ideas.

**Workloads and benchmarks**
- riscv-tests for correctness checks.
- Embench for comparing cache and chiplet configurations.

## 6. Mentor feedback

> Looks good, but would be nice to see some details about what specifically you plan to simulate,
> what FPGAs you are going to use, etc. Not sure if Chipyard has much of a reference flow for these
> things.

How we address it: section 3 now names what we simulate (a Rocket SoC swept over L1/L2 cache
parameters on riscv-tests and Embench). The FPGA board is chosen as the first step of the FPGA
workstream and recorded in `examples/fpga/README.md`.

---

## Appendix: original project description (from the mentor)

**8. Chippy: An SoC Design Framework for Integrating Cores, Accelerators, and Other Peripherals (Rohan Kumar)**

Chipyard [1] is currently used for essentially all Berkeley chips taped out with a RISC-V processor.
However, Chipyard is fairly clunky, with each new project needing to clone all of Chipyard and set
up a complex Conda environment even for something as simple as an MMIO peripheral. We are currently
working on Chippy [2], which aims to be a mini, modular version of Chipyard. Chippy is being used to
develop Iris [3], a chiplet with vector cores, matrix accelerators, and UCIe interfaces. Chippy also
aims to change how simulations are run from a Makefile-based flow to Scala functions that enable
higher levels of configuration/automation. The goal is for Chippy to have feature parity with
Chipyard, with example projects demonstrating how to use Chippy for practical use cases.

The goal of this project is to build on Chippy's capabilities to enable more complex simulations,
FPGA integration, and easier reuse. Interested students could also explore chiplet architectures and
system bring-up features with Chippy. These projects would entail:

- a) Using Chippy's modularity to enable parallelized architecture exploration and simulation, for
  example, by spawning 10 simulations in parallel that use different cache parameters and comparing
  performance across different workloads. Students may also explore agentic AI flows related to this
  topic within the CHIA (Chipyard Intelligent Agents) framework.
- b) Setting up the infrastructure for chiplet simulations with unique binaries/behavior for each
  chiplet, potentially scaling up to larger networks of chiplets. Currently, Chipyard has only really
  been used to simulate 2-chiplet systems. Integrate with the parallel simulation infrastructure to
  compare different chiplet architectures and workloads.
- c) Enable chiplet emulation/bringup on FPGAs:
  - Multiplex addressing an arbitrary number of chiplets over a single FPGA
  - Test more interesting workloads across multi-chiplet systems
  - Emulate UCIe links on FPGA(s)
- d) Investigate building interesting digital IP/chips/chiplet systems.

References:
1. Chipyard: https://github.com/ucb-bar/chipyard
2. Chippy: https://github.com/ucb-substrate/chippy
3. Iris (chiplet system using Chippy): https://github.com/ucb-substrate/iris
