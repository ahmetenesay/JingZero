package net.chiretallyn.gradle.televiewer

/**
 * Colorful log formatter with ANSI codes, Unicode, emojis, and text styling.
 *
 * Supports:
 *   - ANSI color codes (foreground and background)
 *   - Text styles: bold, italic, underline, strikethrough
 *   - Unicode box-drawing characters
 *   - Emoji prefixes for task types
 *   - Smart log message formatting with pattern matching
 */
class ColorfulLogFormatter {

    // ANSI escape codes
    private static final String RESET = '\033[0m'
    private static final String BOLD = '\033[1m'
    private static final String ITALIC = '\033[3m'
    private static final String UNDERLINE = '\033[4m'
    private static final String STRIKETHROUGH = '\033[9m'

    // Foreground colors
    private static final String BLACK = '\033[30m'
    private static final String RED = '\033[31m'
    private static final String GREEN = '\033[32m'
    private static final String YELLOW = '\033[33m'
    private static final String BLUE = '\033[34m'
    private static final String MAGENTA = '\033[35m'
    private static final String CYAN = '\033[36m'
    private static final String WHITE = '\033[37m'
    private static final String GRAY = '\033[90m'

    // Bright foreground colors
    private static final String BRIGHT_RED = '\033[91m'
    private static final String BRIGHT_GREEN = '\033[92m'
    private static final String BRIGHT_YELLOW = '\033[93m'
    private static final String BRIGHT_BLUE = '\033[94m'
    private static final String BRIGHT_MAGENTA = '\033[95m'
    private static final String BRIGHT_CYAN = '\033[96m'

    // Background colors
    private static final String BG_BLACK = '\033[40m'
    private static final String BG_RED = '\033[41m'
    private static final String BG_GREEN = '\033[42m'
    private static final String BG_YELLOW = '\033[43m'
    private static final String BG_BLUE = '\033[44m'
    private static final String BG_MAGENTA = '\033[45m'
    private static final String BG_CYAN = '\033[46m'
    private static final String BG_WHITE = '\033[47m'

    private final PrintStream out
    private final PrintStream err

    ColorfulLogFormatter() {
        this.out = System.out
        this.err = System.err
    }

    ColorfulLogFormatter(PrintStream out, PrintStream err) {
        this.out = out
        this.err = err
    }

    // ==================== Basic Output ====================

    void print(String message) {
        out.print(message)
    }

    void println(String message) {
        out.println(message)
    }

    void println() {
        out.println()
    }

    // ==================== Text Styles ====================

    void printBold(String message) {
        out.print("${BOLD}${message}${RESET}")
    }

    void printItalic(String message) {
        out.print("${ITALIC}${message}${RESET}")
    }

    void printUnderline(String message) {
        out.print("${UNDERLINE}${message}${RESET}")
    }

    void printStrikethrough(String message) {
        out.print("${STRIKETHROUGH}${message}${RESET}")
    }

    void printBoldItalic(String message) {
        out.print("${BOLD}${ITALIC}${message}${RESET}")
    }

    void printBoldUnderline(String message) {
        out.print("${BOLD}${UNDERLINE}${message}${RESET}")
    }

    void printIndented(String message) {
        out.print("  ${message}")
    }

    // ==================== Colors ====================

    void printRed(String message) {
        out.print("${RED}${message}${RESET}")
    }

    void printGreen(String message) {
        out.print("${GREEN}${message}${RESET}")
    }

    void printYellow(String message) {
        out.print("${YELLOW}${message}${RESET}")
    }

    void printBlue(String message) {
        out.print("${BLUE}${message}${RESET}")
    }

    void printMagenta(String message) {
        out.print("${MAGENTA}${message}${RESET}")
    }

    void printCyan(String message) {
        out.print("${CYAN}${message}${RESET}")
    }

    void printGray(String message) {
        out.print("${GRAY}${message}${RESET}")
    }

    void printBrightRed(String message) {
        out.print("${BRIGHT_RED}${message}${RESET}")
    }

    void printBrightGreen(String message) {
        out.print("${BRIGHT_GREEN}${message}${RESET}")
    }

    void printBrightYellow(String message) {
        out.print("${BRIGHT_YELLOW}${message}${RESET}")
    }

    void printBrightBlue(String message) {
        out.print("${BRIGHT_BLUE}${message}${RESET}")
    }

    void printBrightCyan(String message) {
        out.print("${BRIGHT_CYAN}${message}${RESET}")
    }

    // ==================== Combined Styles ====================

    void printBoldRed(String message) {
        out.print("${BOLD}${RED}${message}${RESET}")
    }

    void printBoldGreen(String message) {
        out.print("${BOLD}${GREEN}${message}${RESET}")
    }

    void printBoldYellow(String message) {
        out.print("${BOLD}${YELLOW}${message}${RESET}")
    }

    void printBoldBlue(String message) {
        out.print("${BOLD}${BLUE}${message}${RESET}")
    }

    void printBoldCyan(String message) {
        out.print("${BOLD}${CYAN}${message}${RESET}")
    }

    void printUnderlineCyan(String message) {
        out.print("${UNDERLINE}${CYAN}${message}${RESET}")
    }

    // ==================== Formatted Output ====================

    void printPercentage(double percentage) {
        def color
        if (percentage < 30) {
            color = GREEN
        } else if (percentage < 70) {
            color = YELLOW
        } else {
            color = RED
        }
        out.print("${color}${String.format('%.1f%%', percentage)}${RESET}")
    }

    void printSize(long bytes) {
        def color = CYAN
        def formatted
        if (bytes >= 1_000_000_000) {
            formatted = String.format('%.2f GB', bytes / 1_000_000_000.0)
        } else if (bytes >= 1_000_000) {
            formatted = String.format('%.2f MB', bytes / 1_000_000.0)
        } else if (bytes >= 1_000) {
            formatted = String.format('%.2f KB', bytes / 1_000.0)
        } else {
            formatted = "${bytes} B"
        }
        out.print("${color}${formatted}${RESET}")
    }

    void printNumber(long number) {
        out.print("${BRIGHT_CYAN}${String.format('%,d', number)}${RESET}")
    }

    void printDuration(long millis) {
        def color = MAGENTA
        def formatted
        if (millis >= 60_000) {
            formatted = String.format('%dm %ds', millis / 60_000, (millis % 60_000) / 1000)
        } else if (millis >= 1_000) {
            formatted = String.format('%ds %dms', millis / 1000, millis % 1000)
        } else {
            formatted = "${millis}ms"
        }
        out.print("${color}${formatted}${RESET}")
    }

    // ==================== Log Message Formatting ====================

    String formatLogMessage(String message) {
        if (!message) return message

        def reCompile = /compile[^(]*Java/i
        def reTask = /> Task :/
        def reUpToDate = / UP-TO-DATE/
        def reNoSource = / NO-SOURCE/
        def reSkipped = / SKIPPED/
        def reBuildSuccess = /BUILD SUCCESSFUL/i
        def reBuildFailed = /BUILD FAILED/i
        def reWarning1 = /^WARNING:/i
        def reWarning2 = /^Note:/i
        def reError1 = /^ERROR:/i
        def reError2 = /exception/i
        def reError3 = /failed/i
        def reConfigure = /Configure project/i
        def rePlugin = /\[Gradle(JargenZstd|AutoWorkers|SystemTeleviewer)\]/

        // Task compilation
        if (message.find(reCompile)) {
            return "🔨 ${message}"
        }

        // Task execution
        if (message.find(reTask)) {
            def taskName = message.replaceAll(/^> Task :/, '').replaceAll(/ .*/, '')
            if (message.find(reUpToDate)) {
                return "  ⚡ ${BOLD}:${taskName}${RESET} ${GRAY}UP-TO-DATE${RESET}"
            } else if (message.find(reNoSource)) {
                return "  ⚡ ${BOLD}:${taskName}${RESET} ${GRAY}NO-SOURCE${RESET}"
            } else if (message.find(reSkipped)) {
                return "  ⚡ ${BOLD}:${taskName}${RESET} ${GRAY}SKIPPED${RESET}"
            } else {
                return "  ▶️  ${BOLD}:${taskName}${RESET}"
            }
        }

        // Build success/failure
        if (message.find(reBuildSuccess)) {
            return "${BG_GREEN}${BOLD}  ✅ BUILD SUCCESSFUL  ${RESET}"
        }
        if (message.find(reBuildFailed)) {
            return "${BG_RED}${BOLD}  ❌ BUILD FAILED  ${RESET}"
        }

        // Warnings
        if (message.find(reWarning1)) {
            return "  ⚠️  ${YELLOW}${message}${RESET}"
        }
        if (message.find(reWarning2)) {
            return "  ⚠️  ${YELLOW}${message}${RESET}"
        }

        // Errors
        if (message.find(reError1)) {
            return "  🔴 ${RED}${message}${RESET}"
        }
        if (message.find(reError2)) {
            return "  🔴 ${RED}${message}${RESET}"
        }
        if (message.find(reError3)) {
            return "  🔴 ${RED}${message}${RESET}"
        }

        // Configuration
        if (message.find(reConfigure)) {
            return "  ⚙️  ${BLUE}${message}${RESET}"
        }

        // Plugin messages
        if (message.find(rePlugin)) {
            return "  📦 ${CYAN}${message}${RESET}"
        }

        return message
    }

    String formatTaskStart(String taskPath) {
        def taskName = taskPath.replaceAll(/^:.*/, '')
        def emoji = getTaskEmoji(taskName)
        return "  ${emoji} ${BOLD}Starting:${RESET} ${CYAN}:${taskName}${RESET}"
    }

    String formatTaskComplete(String taskPath, boolean succeeded, long duration) {
        def taskName = taskPath.replaceAll(/^:.*/, '')
        def emoji = getTaskEmoji(taskName)

        if (succeeded) {
            def durationStr
            if (duration >= 1_000) {
                durationStr = String.format('%.1fs', duration / 1000.0)
            } else {
                durationStr = "${duration}ms"
            }
            return "  ${emoji} ${GREEN}✔️  Completed:${RESET} ${CYAN}:${taskName}${RESET} ${GRAY}(${durationStr})${RESET}"
        } else {
            return "  ${emoji} ${RED}❌ Failed:${RESET} ${CYAN}:${taskName}${RESET}"
        }
    }

    String formatTaskFailure(String taskPath, String errorMessage) {
        def taskName = taskPath.replaceAll(/^:.*/, '')
        def emoji = getTaskEmoji(taskName)
        return "  ${emoji} ${BOLD}${RED}❌ Failed:${RESET} ${CYAN}:${taskName}${RESET}\n" +
               "         ${RED}└─ ${errorMessage}${RESET}"
    }

    // ==================== Task Type Emojis ====================

    private String getTaskEmoji(String taskName) {
        def name = taskName.toLowerCase()

        def reCompile = /compile/
        def reTest = /test/
        def reJar = /jar/
        def reArchive = /archive/
        def reZstd = /zstd/
        def reProcessResource = /process.*resource/
        def reReobf = /reobf/
        def reDownload = /download/
        def reUpload = /upload/
        def reClean = /clean/
        def reBuild = /build/
        def reAssemble = /assemble/
        def reCheck = /check/
        def reGenerate = /generate/
        def reExtract = /extract/
        def reCopy = /copy/
        def reDelete = /delete/
        def reRemove = /remove/
        def reCreate = /create/

        if (name.find(reCompile)) return '🔨'
        if (name.find(reTest)) return '🧪'
        if (name.find(reJar) || name.find(reArchive)) return '📦'
        if (name.find(reZstd)) return '🗜️'
        if (name.find(reProcessResource)) return '📄'
        if (name.find(reReobf)) return '🔄'
        if (name.find(reDownload)) return '⬇️'
        if (name.find(reUpload)) return '⬆️'
        if (name.find(reClean)) return '🧹'
        if (name.find(reBuild) || name.find(reAssemble)) return '🏗️'
        if (name.find(reCheck)) return '✅'
        if (name.find(reGenerate)) return '✨'
        if (name.find(reExtract)) return '📤'
        if (name.find(reCopy)) return '📋'
        if (name.find(reDelete) || name.find(reRemove)) return '🗑️'
        if (name.find(reCreate)) return '➕'

        return '📌'
    }

    // ==================== Progress Bar ====================

    void printProgressBar(String label, int current, int total, int width = 30) {
        def ratio = (float) current / total
        def percentage = ratio * 100
        def filled = (int) (ratio * width)
        def emptyCount = width - filled

        def filledBar = '█' * filled
        def emptyBar = '░' * emptyCount
        def bar = BRIGHT_GREEN + filledBar + GRAY + emptyBar + RESET
        def percentStr = String.format('%3.0f%%', percentage)

        out.print('  ' + BOLD + label + RESET + ': ' + bar + ' ' + percentStr)
        out.println(' ' + CYAN + current + '/' + total + RESET)
    }

    // ==================== Box Drawing ====================

    void printBox(String title, List<String> content) {
        def width = title.length() + 4
        for (String line : content) {
            if (line.length() + 2 > width) {
                width = line.length() + 2
            }
        }

        def topBorder = '═' * width
        def midBorder = '─' * width
        def titlePadding = ' ' * (width - title.length() - 2)

        out.println('╔' + topBorder + '╗')
        out.println('║ ' + BOLD + title + RESET + titlePadding + '║')
        out.println('╟' + midBorder + '╢')

        for (String line : content) {
            def linePadding = ' ' * (width - line.length() - 2)
            out.println('║ ' + line + linePadding + '║')
        }

        out.println('╚' + topBorder + '╝')
    }

    // ==================== Error Formatting ====================

    void printError(String message, Throwable throwable) {
        err.println("${BG_RED}${BOLD}  ❌ ERROR  ${RESET}")
        err.println("  ${RED}${message}${RESET}")

        if (throwable) {
            err.println("  ${RED}└─ ${throwable.class.simpleName}: ${throwable.message}${RESET}")

            // Print first few stack trace lines
            def stackTrace = throwable.stackTrace
            if (stackTrace && stackTrace.length > 0) {
                err.println("     ${GRAY}at ${stackTrace[0]}${RESET}")
                if (stackTrace.length > 1) {
                    err.println("     ${GRAY}at ${stackTrace[1]}${RESET}")
                }
            }
        }
        err.println()
    }
}
