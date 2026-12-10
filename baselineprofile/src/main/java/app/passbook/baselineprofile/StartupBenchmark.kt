package app.passbook.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold start to Home on the sample ledger (the returning-owner path), timed twice: with nothing compiled ahead of time, and with
 * the baseline profile installed and compiled. The difference is what the profile buys. Run on the `benchmarkPerf` variant.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun startupNoCompilation() = startup(CompilationMode.None())

    @Test fun startupBaselineProfile() = startup(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun startup(mode: CompilationMode) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = mode,
        startupMode = StartupMode.COLD,
        iterations = 10,
        // Sample data is entered once, through the welcome page, before anything is timed.
        setupBlock = { pressHome(); startActivityAndWait(); enterSampleDataIfWelcome(); pressHome() },
    ) {
        startActivityAndWait()
        awaitHome()
    }
}
