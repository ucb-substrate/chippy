package examples.parallelsim

import java.nio.file.Paths
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

import org.scalatest.funspec.AnyFunSpec
import _root_.circt.stage.ChiselStage
import os.Path

object SpecPaths {
  val root = Path(Paths.get(sys.env("MILL_TEST_RESOURCE_DIR")).toAbsolutePath) / os.up / os.up
  val buildRoot = root / "build"
  val softwareDir = root / os.up / "software"
  val repoRoot = root / os.up / os.up
}

class ParallelSimSpec extends AnyFunSpec {
  import SpecPaths._

  private def envInt(name: String): Option[Int] = sys.env.get(name).flatMap(_.toIntOption)

  describe("ParallelSim") {
    it("should generate valid System Verilog for every design point") {
      ExampleSweep.designs.foreach { d =>
        ChiselStage.emitSystemVerilogFile(
          new SimTop()(d.params),
          args = Array("--target-dir", (buildRoot / "elaborate" / d.name).toString)
        )
      }
    }

    // Needs a simulator (Verilator 5, or VCS with PARSIM_BACKEND=vcs), $RISCV
    // pointing at a spike/fesvr install, and `make` run in examples/software.
    it("should sweep the hello programs over the example cache configs") {
      val stamp = LocalDateTime.now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
      val backend = sys.env.get("PARSIM_BACKEND") match {
        case Some("vcs") => Backend.Vcs(repoRoot)
        case _           => Backend.Verilator(
            jobs = envInt("PARSIM_VERILATOR_JOBS").getOrElse(4),
            dramsim2 = Some(repoRoot / "DRAMSim2")
          )
      }
      // GNU make (used by Verilator) cannot build under a path with spaces, so
      // fall back to ~/.cache when the checkout has one. PARSIM_OUT_DIR overrides.
      val sweepsDir = sys.env.get("PARSIM_OUT_DIR").filter(_.nonEmpty).map(os.Path(_)).getOrElse {
        val local = buildRoot / "sweeps"
        if (local.toString.exists(_.isWhitespace)) os.home / ".cache" / "chippy-parallel-sim" / "sweeps"
        else local
      }
      val defaults = SweepOptions(outDir = sweepsDir / stamp)
      val options = defaults.copy(
        backend = backend,
        buildParallelism = envInt("PARSIM_BUILD_JOBS").getOrElse(defaults.buildParallelism),
        runParallelism = envInt("PARSIM_RUN_JOBS").getOrElse(defaults.runParallelism),
        fast = sys.env.get("PARSIM_FAST").contains("1")
      )
      // PARSIM_BINARIES: comma-separated absolute paths to run instead of the
      // examples/software hello programs.
      val binaries = sys.env.get("PARSIM_BINARIES").filter(_.nonEmpty) match {
        case Some(list) => list.split(",").toSeq.map(_.trim).filter(_.nonEmpty).map(os.Path(_))
        case None       => ExampleSweep.programs.map(p => softwareDir / s"$p.riscv")
      }

      // PARSIM_DESIGNS: comma-separated design names to run (default: all).
      val designs = sys.env.get("PARSIM_DESIGNS").filter(_.nonEmpty) match {
        case Some(list) =>
          val names = list.split(",").map(_.trim).toSet
          ExampleSweep.designs.filter(d => names(d.name))
        case None => ExampleSweep.designs
      }
      val plusArgs = sys.env.get("PARSIM_PLUSARGS").toSeq.flatMap(_.split("\\s+")).filter(_.nonEmpty)

      val results = Sweep.run(designs, binaries, options.copy(plusArgs = plusArgs))

      assert(results.size == designs.size * binaries.size)
      assert(os.exists(options.outDir / "results.csv"))
      assert(os.exists(options.outDir / "results.json"))
      val failed = results.filterNot(_.passed)
      assert(failed.isEmpty, failed.map(r => s"${r.design.name}/${r.binary.last}: ${r.status.name} (${r.log})").mkString("\n"))
      assert(results.forall(_.cycles.exists(_ > 0)))
    }
  }
}
