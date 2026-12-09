package com.jarvis.assistant.study.coding

import java.util.Locale

/**
 * Builds a [CodeLesson] out of either (a) raw code plus per-chunk notes produced by the AI on the
 * Android side, or (b) a small library of built-in, deterministic lessons so the Live Coding feature
 * still teaches something correct offline and so the pipeline can be unit-tested without a model.
 *
 * It never emits a lesson whose explanation precedes its code: explanations are attached to the exact
 * segment they describe, so ordering is correct by construction.
 */
object CodeLessonPlanner {

    /**
     * Assemble a validated lesson from AI output. [segments] are taken in writing order; any segment
     * missing an explanation is backfilled from its caption so code is never written silently.
     */
    fun fromSegments(
        language: String,
        concept: String,
        intro: String,
        segments: List<CodeSegment>,
        expectedOutput: String = "",
        commonMistakes: List<String> = emptyList(),
        realWorld: List<String> = emptyList()
    ): CodeLesson {
        val cleaned = segments
            .filter { it.code.isNotEmpty() }
            .map { seg ->
                if (seg.explanation.isBlank()) {
                    val fallback = seg.caption.ifBlank { "This part of the ${language} code." }
                    seg.copy(explanation = fallback)
                } else seg
            }
        return CodeLesson(
            language = language,
            concept = concept,
            intro = intro.ifBlank { "Let's learn $concept in $language, step by step." },
            segments = cleaned,
            expectedOutput = expectedOutput,
            commonMistakes = commonMistakes,
            realWorld = realWorld
        )
    }

    /** A built-in lesson for a known concept, or a minimal generic skeleton otherwise. */
    fun plan(language: String, concept: String): CodeLesson {
        val lang = language.trim().ifBlank { "Python" }
        val key = concept.lowercase(Locale.ROOT)
        return when {
            lang.equals("Python", true) && "recursion" in key -> pythonRecursion()
            lang.equals("Python", true) && "function" in key -> pythonFunctions()
            lang.equals("Python", true) && ("loop" in key || "for" in key || "while" in key) -> pythonLoops()
            lang.equals("Java", true) && ("function" in key || "method" in key) -> javaMethods()
            lang.equals("JavaScript", true) && "function" in key -> jsFunctions()
            else -> generic(lang, concept)
        }
    }

    private fun pythonFunctions(): CodeLesson = CodeLesson(
        language = "Python",
        concept = "functions",
        intro = "A function is a reusable block of code with a name. You define it once and call it whenever you need it.",
        segments = listOf(
            CodeSegment(
                code = "def greet(name):\n",
                caption = "Function header",
                explanation = "We start with the keyword def, then the function name greet, then its parameter name in brackets. name is an input the caller will pass in. The colon opens the function body."
            ),
            CodeSegment(
                code = "    return f\"Hello, {name}!\"\n",
                caption = "Return value",
                explanation = "Indented by four spaces, this line is the body. return sends a value back to the caller. The f-string drops the value of name straight into the text, so greet produces a personalised greeting."
            ),
            CodeSegment(
                code = "\nprint(greet(\"Sukant\"))\n",
                caption = "Calling the function",
                explanation = "Now we call greet with the argument \"Sukant\". The function returns the greeting, and print shows it on screen."
            )
        ),
        expectedOutput = "Hello, Sukant!",
        commonMistakes = listOf(
            "Forgetting the colon after the parameter list.",
            "Not indenting the function body.",
            "Writing print inside the function when you meant to return a value."
        ),
        realWorld = listOf(
            "Wrapping repeated logic so you write it once and reuse it.",
            "Giving a block of code a clear name that documents intent."
        )
    )

    private fun pythonLoops(): CodeLesson = CodeLesson(
        language = "Python",
        concept = "loops",
        intro = "A loop repeats a block of code. A for loop walks over a sequence of values one at a time.",
        segments = listOf(
            CodeSegment(
                code = "for i in range(3):\n",
                caption = "Loop header",
                explanation = "for takes each value from range(3), which yields 0, 1 and 2, and stores it in i. The colon opens the loop body."
            ),
            CodeSegment(
                code = "    print(i)\n",
                caption = "Loop body",
                explanation = "The indented body runs once per value of i, printing 0, then 1, then 2."
            )
        ),
        expectedOutput = "0\n1\n2",
        commonMistakes = listOf(
            "Expecting range(3) to include 3 (it stops before it).",
            "Forgetting to indent the loop body."
        ),
        realWorld = listOf("Processing every item in a list.", "Repeating an action a fixed number of times.")
    )

    private fun pythonRecursion(): CodeLesson = CodeLesson(
        language = "Python",
        concept = "recursion",
        intro = "Recursion is when a function calls itself to solve a smaller version of the same problem. Every recursion needs a base case that stops it, and a recursive case that moves toward that base case.",
        segments = listOf(
            CodeSegment(
                code = "def factorial(n):\n",
                caption = "Function header",
                explanation = "We define factorial, which takes a single number n. It will compute n! by calling itself on a smaller number."
            ),
            CodeSegment(
                code = "    if n <= 1:\n        return 1\n",
                caption = "Base case",
                explanation = "This is the base case, the stopping condition. factorial of 0 or 1 is 1, so we return 1 directly without calling ourselves again. Without a base case the function would call itself forever."
            ),
            CodeSegment(
                code = "    return n * factorial(n - 1)\n",
                caption = "Recursive case",
                explanation = "Here the function calls itself with n - 1, a smaller problem, and multiplies the result by n. Each call peels off one number until it reaches the base case, then the results multiply back up."
            ),
            CodeSegment(
                code = "\nprint(factorial(5))\n",
                caption = "Calling it",
                explanation = "factorial(5) expands to 5 * 4 * 3 * 2 * 1, which is 120. print shows the final value."
            )
        ),
        expectedOutput = "120",
        commonMistakes = listOf(
            "Forgetting the base case, which causes infinite recursion and a RecursionError.",
            "Making the recursive call on a value that does not get smaller, so the base case is never reached.",
            "Forgetting to return the result of the recursive call."
        ),
        realWorld = listOf(
            "Walking tree and folder structures where each node can contain more nodes.",
            "Divide-and-conquer algorithms such as merge sort and quicksort."
        )
    )

    private fun javaMethods(): CodeLesson = CodeLesson(
        language = "Java",
        concept = "functions",
        intro = "In Java, reusable blocks of code are called methods. A method declares the type of value it returns, its name, and its typed parameters.",
        segments = listOf(
            CodeSegment(
                code = "public class Main {\n",
                caption = "Class wrapper",
                explanation = "Java code lives inside a class. We declare a public class named Main to hold our method and program entry point."
            ),
            CodeSegment(
                code = "    static int add(int a, int b) {\n",
                caption = "Method header",
                explanation = "static means the method belongs to the class, not an object. int is the return type, add is the name, and (int a, int b) are two typed parameters. The brace opens the method body."
            ),
            CodeSegment(
                code = "        return a + b;\n    }\n",
                caption = "Return value",
                explanation = "return sends back the sum of a and b. In Java every statement ends with a semicolon, and the closing brace ends the method."
            ),
            CodeSegment(
                code = "\n    public static void main(String[] args) {\n        System.out.println(add(2, 3));\n    }\n}\n",
                caption = "Running it",
                explanation = "main is where the program starts. We call add(2, 3), which returns 5, and System.out.println prints it. The last brace closes the class."
            )
        ),
        expectedOutput = "5",
        commonMistakes = listOf(
            "Forgetting the semicolon at the end of a statement.",
            "Mismatching the declared return type and the value you return.",
            "Writing the method outside the class."
        ),
        realWorld = listOf(
            "Breaking an Android feature into small, named, testable methods.",
            "Reusing calculation logic across different screens."
        )
    )

    private fun jsFunctions(): CodeLesson = CodeLesson(
        language = "JavaScript",
        concept = "functions",
        intro = "A JavaScript function groups reusable logic. You can declare it with the function keyword and call it with arguments.",
        segments = listOf(
            CodeSegment(
                code = "function add(a, b) {\n",
                caption = "Function header",
                explanation = "The function keyword starts the declaration. add is the name and (a, b) are its parameters. JavaScript is not typed here, so a and b can be any numbers. The brace opens the body."
            ),
            CodeSegment(
                code = "  return a + b;\n}\n",
                caption = "Return value",
                explanation = "return sends the sum back to the caller. The closing brace ends the function body."
            ),
            CodeSegment(
                code = "\nconsole.log(add(2, 3));\n",
                caption = "Calling it",
                explanation = "We call add(2, 3), which returns 5, and console.log prints it to the console."
            )
        ),
        expectedOutput = "5",
        commonMistakes = listOf(
            "Forgetting to return a value, which makes the function return undefined.",
            "Mismatched or missing braces.",
            "Confusing console.log (prints) with return (sends a value back)."
        ),
        realWorld = listOf(
            "Handling a button click on a web page.",
            "Reusing validation logic across a form."
        )
    )

    private fun generic(language: String, concept: String): CodeLesson = CodeLesson(
        language = language,
        concept = concept,
        intro = "Let's learn $concept in $language with a short, runnable example.",
        segments = listOf(
            CodeSegment(
                code = "// $concept example in $language\n",
                caption = "Overview",
                explanation = "We'll build a small $concept example in $language and explain each line as it appears."
            )
        ),
        expectedOutput = ""
    )
}
