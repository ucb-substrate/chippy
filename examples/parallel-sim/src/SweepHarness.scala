package examples.parallelsim

import chisel3._
import chisel3.util._
import chisel3.experimental.{DoubleParam, ExtModule, IntParam}
import chisel3.experimental.dataview._
import org.chipsalliance.cde.config.Parameters
import org.chipsalliance.diplomacy.lazymodule._

import freechips.rocketchip.jtag.JTAGIO
import freechips.rocketchip.devices.debug.SimJTAG
import sifive.blocks.devices.uart.UARTPortIO
import testchipip.uart.UARTAdapter
import testchipip.dram.FastRAM
import testchipip.tsi.SerialRAM
import testchipip.serdes.{DecoupledExternalSyncPhitIO, SerialTLKey, TLSerdesser}
import edu.berkeley.cs.chippy.TSIIO

/** Simulation harness for sweeps.
  *
  * This is the `rocket-config` harness with two changes, both so one compiled
  * simulator can be reused for every binary:
  *
  *  1. The binary is not baked into the RTL. [[ProgramSimTSI]] always loads
  *     [[SweepHarness.programFile]] from the simulator's working directory, and
  *     the sweep runs each simulation in its own directory with that name
  *     linked to the binary it should run.
  *  2. The harness counts clock cycles from reset and [[SweepTestDriver]]
  *     prints the count on success, so the sweep can report it.
  */
object SweepHarness {

  /** Name, relative to the simulator's working directory, of the binary the
    * simulator loads. */
  val programFile = "program.riscv"

  /** Clock frequency of the simulated SoC. */
  val digitalFreqMHz = 500

  /** Line the test driver prints on success, followed by the cycle count. */
  val cyclesTag = "PARSIM_CYCLES"

  /** Line the test driver prints on success. */
  val successTag = "Test completed successfully."

  /** Line the test driver prints when the program exits with an error. */
  val failedTag = "*** FAILED ***"
}

class ClockSourceIO extends Bundle {
  val power = Input(Bool())
  val gate = Input(Bool())
  val clk = Output(Clock())
}

/** Drives a clock at the given frequency in MHz. Copied from `rocket-config`. */
class ClockSourceAtFreqMHz(val freqMHz: Double)
    extends BlackBox(Map("PERIOD" -> DoubleParam(1000 / freqMHz)))
    with HasBlackBoxInline {
  val io = IO(new ClockSourceIO)
  val moduleName = this.getClass.getSimpleName

  setInline(
    s"$moduleName.v",
    s"""
      |module $moduleName #(parameter PERIOD="") (
      |    input power,
      |    input gate,
      |    output clk);
      |  timeunit 1ns/1ps;
      |  reg clk_i = 1'b0;
      |  always #(PERIOD/2.0) clk_i = ~clk_i & (power & ~gate);
      |  assign clk = clk_i;
      |endmodule
      |""".stripMargin
  )
}

/** Drives reset, prints the cycle count and finishes on success, and aborts
  * after a 1 s (simulated) timeout. Like the `rocket-config` TestDriver, plus
  * the `cycles` input, and the `exit` input (the TSI exit status), which it
  * checks itself rather than leaving to a Chisel `assert`: those live in the
  * verification layer, which a sweep leaves out by default.
  */
class SweepTestDriver extends ExtModule {
  val success = IO(Input(Bool()))
  val cycles = IO(Input(UInt(64.W)))
  val exit = IO(Input(UInt(32.W)))
  val reset = IO(Output(Bool()))
  setInline(
    "SweepTestDriver.v",
    s"""module SweepTestDriver(
      | input success,
      | input [63:0] cycles,
      | input [31:0] exit,
      | output reg reset
      |);
      |`ifdef DEBUG
      | reg [2047:0] fsdbfile = 0;
      |`endif
      | // +heartbeat=N prints the cycle count every N cycles, to watch a long
      | // simulation make progress.
      | reg [63:0] heartbeat = 0;
      | initial begin
      |   if (!$$value$$plusargs("heartbeat=%d", heartbeat)) heartbeat = 0;
      |`ifdef DEBUG
      |   if ($$value$$plusargs("fsdbfile=%s", fsdbfile)) begin
      |`ifdef FSDB
      |     $$fsdbDumpfile(fsdbfile);
      |     $$fsdbDumpvars(0, SimTop, "+all");
      |`else
      |     $$fdisplay(32'h80000002, "Error: +fsdbfile passed but compile did not enable +define+FSDB");
      |     $$fatal;
      |`endif
      |   end
      |`endif
      |   $$display("Resetting chip for 10 ns");
      |   reset = 1'b1;
      |   #10;
      |   reset = 1'b0;
      |   #1000000000;
      |   $$display("Test timed out!");
      |   $$fatal;
      | end
      | always @(posedge success) begin
      |   $$display("${SweepHarness.cyclesTag} %0d", cycles);
      |   $$display("${SweepHarness.successTag}");
      |`ifdef DEBUG
      |`ifdef FSDB
      |   $$fsdbDumpoff;
      |`endif
      |`endif
      |   $$finish;
      | end
      | always @(cycles) begin
      |   if (heartbeat != 0 && cycles != 0 && cycles % heartbeat == 0)
      |   begin
      |     $$display("[heartbeat] %0d cycles", cycles);
      |     $$fflush;
      |   end
      | end
      | always @(exit) begin
      |   if (exit >= 2) begin
      |     $$display("${SweepHarness.failedTag} (exit code = %0d)", exit >> 1);
      |     $$fatal;
      |   end
      | end
      |endmodule
    """.stripMargin
  )
}

/** chippy's `SimTSI`, except the binary is always [[SweepHarness.programFile]]
  * in the working directory instead of a path fixed at elaboration.
  *
  * Its Verilog and DPI C++ (`resources/vsrc/ProgramSimTSI.sv`,
  * `resources/csrc/ProgramSimTSI.cc`) build fesvr's arguments in C++ rather
  * than passing a `string` array through DPI. chippy's `SimTSI.cc` reads that
  * array as `char*`, which only VCS provides; under Verilator it crashes. The
  * TSI/HTIF C++ itself is chippy's.
  *
  * @param fast also pass `+loadmem=program.riscv`, for a `FastRAM` harness
  */
class ProgramSimTSI(fast: Boolean = false)
    extends BlackBox(Map("FAST" -> IntParam(if (fast) 1 else 0)))
    with HasBlackBoxResource {

  val io = IO(new Bundle {
    val clock = Input(Clock())
    val reset = Input(Bool())
    val tsi = Flipped(new TSIIO)
    val exit = Output(UInt(32.W))
  })

  addResource("/vsrc/ProgramSimTSI.sv")
  addResource("/csrc/ProgramSimTSI.cc")
  addResource("/csrc/testchip_htif.cc")
  addResource("/csrc/testchip_htif.h")
  addResource("/csrc/testchip_tsi.cc")
  addResource("/csrc/testchip_tsi.h")
}

/** Wiring helpers, copied from `rocket-config`'s `RocketChipHarness` but
  * booting through [[ProgramSimTSI]]. */
object SweepHarnessConnections {
  implicit val tsiView: DataView[testchipip.tsi.TSIIO, TSIIO] =
    DataView(_ => new TSIIO, _.in -> _.in, _.out -> _.out)

  def connectUart(uart: UARTPortIO, digitalFreqMHz: Int): Unit = {
    val div =
      (digitalFreqMHz.toDouble * 1000000 / uart.c.initBaudRate.toDouble).toInt
    UARTAdapter.connect(Seq(uart), div, false)
  }

  def connectJtag(jtag: JTAGChipIO, clock: Clock, reset: Reset): Bool = {
    val dtm_success = WireInit(false.B)
    val jtag_wire = Wire(new JTAGIO)
    jtag_wire.TDO.data := jtag.TDO
    jtag_wire.TDO.driven := true.B
    jtag.TCK := jtag_wire.TCK
    jtag.TMS := jtag_wire.TMS
    jtag.TDI := jtag_wire.TDI
    val sim_jtag = Module(new SimJTAG(tickDelay = 3))
    sim_jtag.connect(jtag_wire, clock, reset.asBool, ~(reset.asBool), dtm_success)
    dtm_success
  }

  /** Returns the TSI exit status: 0 while running, `code << 1 | 1` on exit. */
  private def connectTsi(tsi: Option[TSIIO], clock: Clock, reset: Reset, fast: Boolean): UInt = {
    val exit = tsi
      .map { s =>
        val sim = Module(new ProgramSimTSI(fast))
        sim.io.clock := clock
        sim.io.reset := reset
        sim.io.tsi <> s
        sim.io.exit
      }
      .getOrElse(0.U)
    exit
  }

  /** Connect a `SerialRAM` (or `FastRAM` when `fast`) and [[ProgramSimTSI]]
    * to the serial-TL port. With `fast`, the binary is preloaded with
    * `+loadmem` instead of being written over TSI. Returns the TSI exit
    * status. */
  def connectSerialTLAndBoot(
      serial_tl: DecoupledExternalSyncPhitIO,
      serdesser: TLSerdesser,
      clock: Clock,
      reset: Reset,
      fast: Boolean
  )(implicit p: Parameters): UInt = {
    if (fast) {
      val ram = Module(LazyModule(new FastRAM(serdesser, p(SerialTLKey)(0), chipId = 0)(serdesser.p)).module)
      ram.io.ser.in <> serial_tl.out
      serial_tl.in <> ram.io.ser.out
      connectTsi(ram.io.tsi.map(_.viewAs[TSIIO]), clock, reset, fast = true)
    } else {
      val ram = Module(LazyModule(new SerialRAM(serdesser, p(SerialTLKey)(0))(serdesser.p)).module)
      ram.io.ser.in <> serial_tl.out
      serial_tl.in <> ram.io.ser.out
      connectTsi(ram.io.tsi.map(_.viewAs[TSIIO]), clock, reset, fast = false)
    }
  }
}

/** Top of every sweep simulation. The binary it runs is chosen at run time. */
class SimTop(fast: Boolean = false)(implicit p: Parameters) extends RawModule {
  val driver = Module(new SweepTestDriver)
  val harness = Module(new TestHarness(fast))
  harness.io.reset := driver.reset
  driver.success := harness.io.success
  driver.cycles := harness.io.cycles
  driver.exit := harness.io.exit
}

class TestHarness(fast: Boolean = false)(implicit p: Parameters) extends RawModule {
  val io = IO(new Bundle {
    val success = Output(Bool())
    val cycles = Output(UInt(64.W))
    val exit = Output(UInt(32.W))
    val reset = Input(Bool())
  })

  val source = Module(new ClockSourceAtFreqMHz(SweepHarness.digitalFreqMHz))
  source.io.power := true.B
  source.io.gate := false.B
  val digitalClock = source.io.clk

  withClockAndReset(digitalClock, io.reset) {
    val cycles = RegInit(0.U(64.W))
    cycles := cycles + 1.U
    io.cycles := cycles

    val chiptop_lazy = LazyModule(new RocketChipTop)
    val chiptop = Module(chiptop_lazy.module)
    chiptop.io.clock := digitalClock
    chiptop.io.reset := io.reset.asAsyncReset
    chiptop.serial_tl.clock_in := digitalClock
    chiptop.chip_id := 0.U

    SweepHarnessConnections.connectUart(chiptop.uart, SweepHarness.digitalFreqMHz)
    val dtm_success = SweepHarnessConnections.connectJtag(chiptop.jtag, digitalClock, io.reset)
    val tsi_exit = SweepHarnessConnections.connectSerialTLAndBoot(
      chiptop.serial_tl,
      chiptop_lazy.system.serdessers(0),
      digitalClock,
      io.reset,
      fast
    )

    io.exit := tsi_exit
    io.success := dtm_success || tsi_exit === 1.U
  }
}
