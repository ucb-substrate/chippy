package examples.parallelsim

/** The example sweep: four cache hierarchies around the `rocket-config`
  * baseline. */
object ExampleSweep {
  val designs: Seq[DesignPoint] = Seq(
    // rocket-config's design: 32 KiB 8-way L1s, 512 KiB 4-way L2
    DesignPoint("baseline", CacheParams()),
    // 8 KiB 2-way L1s
    DesignPoint("small-l1", CacheParams(l1iWays = 2, l1dWays = 2)),
    // 4 KiB 2-way L1s and a 128 KiB L2
    DesignPoint("tiny", CacheParams(l1iSets = 32, l1iWays = 2, l1dSets = 32, l1dWays = 2, l2KB = 128)),
    // baseline L1s and a 1 MiB 8-way L2
    DesignPoint("big-l2", CacheParams(l2KB = 1024, l2Ways = 8))
  )

  /** Programs from examples/software. */
  val programs: Seq[String] = Seq("hello", "hello0", "hello1")
}
