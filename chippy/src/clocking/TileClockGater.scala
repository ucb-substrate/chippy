package edu.berkeley.cs.chippy.clocking

import chisel3._
import chisel3.util._
import chisel3.experimental.Analog

import org.chipsalliance.cde.config._
import freechips.rocketchip.subsystem._
import freechips.rocketchip.diplomacy._
import freechips.rocketchip.prci._
import freechips.rocketchip.util._
import freechips.rocketchip.tilelink._
import freechips.rocketchip.devices.tilelink._
import freechips.rocketchip.regmapper._
import freechips.rocketchip.subsystem._

/** This node adds clock gating control registers. If deploying on a platform
  * which does not support clock gating, deasserting the enable flag will
  * generate the registers, preserving the same memory map and behavior, but
  * will not generate any gaters
  *
  * Each tile's enable (1 = running, the reset value) is a register on the bus
  * clock, reset by the bus reset. It crosses into the tile's ungated clock
  * through a 3-flop synchronizer, reset by the incoming clock group's reset,
  * before the gate latch. HasChippyPRCI places this node ahead of the tile
  * reset setter, so a software tile reset changes neither: a tile can be
  * gated while held in reset. A gated tile's synchronous resets see no clock,
  * so open the gate before resetting a tile.
  */
class TileClockGater(address: BigInt, beatBytes: Int)(implicit
    p: Parameters,
    valName: ValName
) extends LazyModule {
  val device = new SimpleDevice(s"clock-gater", Nil)
  val clockNode = ClockGroupIdentityNode()
  val tlNode = TLRegisterNode(
    Seq(AddressSet(address, 4096 - 1)),
    device,
    "reg/control",
    beatBytes = beatBytes
  )
  lazy val module = new LazyModuleImp(this) {
    val sources = clockNode.in.head._1.member.data.toSeq
    val sinks = clockNode.out.head._1.member.elements.toSeq
    val nSinks = sinks.size
    val regs = (0 until nSinks).map({ i =>
      val sinkName = sinks(i)._1
      val reg = Module(new AsyncResetRegVec(w = 1, init = 1))
      if (sinkName.contains("tile")) {
        println(s"${(address + i * 4).toString(16)}: Tile $sinkName clock gate")
        val en = withClockAndReset(
          sources(i).clock,
          sources(i).reset.asAsyncReset
        ) {
          AsyncResetSynchronizerShiftReg(
            reg.io.q,
            sync = 3,
            init = 1,
            name = Some(s"${sinkName}_en_sync")
          )
        }
        sinks(i)._2.clock := ClockGate(sources(i).clock, en.asBool)
        sinks(i)._2.reset := sources(i).reset
      } else {
        sinks(i)._2 := sources(i)
      }
      reg
    })
    tlNode.regmap((0 until nSinks).map({ i =>
      i * 4 -> Seq(RegField.rwReg(1, regs(i).io))
    }): _*)
  }
}
