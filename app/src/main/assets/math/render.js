/* Only local, preinstalled math rendering; never evaluates a reply. */
(function () {
    "use strict";
    const nodes = document.querySelectorAll(".tex");
    const answer = document.getElementById("answer");
    if (!answer || typeof katex !== "object" || typeof katex.render !== "function") return;
    const equations = [];
    const tables = document.querySelectorAll(".math-table");
    for (const node of nodes) {
        const tex = node.textContent;
        const raw = node.dataset.raw;
        const display = node.dataset.display === "1";
        try {
            katex.render(tex, node, {
                displayMode: display,
                throwOnError: true, trust: false, strict: "warn", maxExpand: 256, maxSize: 30,
                output: "htmlAndMathml"
            });
            // Preserve the single KaTeX DOM including its original MathML/accessibility tree.
            equations.push({ node: node, display: display, view: null, content: null,
                region: node.closest(".math-cell-line") });
        } catch (_) {
            node.textContent = raw;
            node.classList.remove("math-block");
            node.classList.add("math-source-fallback");
        }
        node.removeAttribute("data-raw");
    }

    // At accessibility-sized fonts or very narrow windows, a fixed three-column
    // table would break header words and make numbers too small. Provide equivalent
    // labeled records below that width; duplicate visual labels are aria-hidden and
    // built only from the already-sanitized rendered table header.
    let labelNodeBudget = 8000;
    for (const table of tables) {
        const head = table.tHead && table.tHead.rows[0];
        if (!head) continue;
        const rowCount = Array.from(table.tBodies).reduce((sum, body) => sum + body.rows.length, 0);
        const estimate = rowCount * (head.querySelectorAll("*").length + head.cells.length * 2);
        // An adversarially complex header should not multiply tens of thousands of
        // KaTeX nodes into every row. It retains the bounded fixed-column layout.
        if (estimate > labelNodeBudget) continue;
        labelNodeBudget -= estimate;
        table.dataset.compactLabels = "1";
        for (const body of table.tBodies) {
            for (const row of body.rows) {
                for (let column = 0; column < row.cells.length; column++) {
                    const cell = row.cells[column];
                    if (!head.cells[column]) continue;
                    const label = document.createElement("div");
                    label.className = "math-cell-label";
                    label.setAttribute("aria-hidden", "true");
                    for (const child of head.cells[column].childNodes) label.appendChild(child.cloneNode(true));
                    cell.insertBefore(label, cell.firstChild);
                    for (const node of label.querySelectorAll(".tex:not(.math-source-fallback)")) {
                        equations.push({ node: node, display: false, view: null, content: null,
                            region: node.closest(".math-cell-line") });
                    }
                }
            }
        }
    }

    function availableWidth() {
        const style = window.getComputedStyle(answer);
        return Math.max(0, Math.floor(answer.clientWidth - (parseFloat(style.paddingLeft) || 0) - (parseFloat(style.paddingRight) || 0)));
    }
    function measure(element) {
        const bounds = element.getBoundingClientRect();
        return { width: Math.max(bounds.width, element.scrollWidth), height: Math.max(bounds.height, element.scrollHeight) };
    }
    function mount(eq) {
        if (eq.view) return;
        const view = document.createElement("span");
        view.className = "math-fit-viewport";
        const content = document.createElement("span");
        content.className = "math-fit-content";
        while (eq.node.firstChild) content.appendChild(eq.node.firstChild);
        view.appendChild(content);
        eq.node.appendChild(view);
        eq.node.classList.add("math-fitted");
        if (!eq.display) eq.node.classList.add("math-wide-inline");
        eq.view = view; eq.content = content;
    }
    function unmount(eq) {
        if (!eq.view) return;
        while (eq.content.firstChild) eq.node.insertBefore(eq.content.firstChild, eq.view);
        eq.view.remove();
        eq.node.classList.remove("math-fitted", "math-wide-inline");
        eq.view = null; eq.content = null;
    }
    function nativeInlineWidth(eq) {
        // Temporary unwrapped width measurement; no cloning or regenerating the expression.
        const node = eq.node;
        node.classList.add("math-probe-inline");
        const width = measure(node).width;
        node.classList.remove("math-probe-inline");
        return width;
    }
    function resetIntrinsic(eq) {
        const content = eq.content;
        content.classList.remove("math-fit-wrap");
        content.style.transform = "none";
        content.style.left = "0px";
        content.style.width = "max-content";
        return measure(content);
    }
    function fit(eq, fullWidth) {
        // 2px on each edge protects glyph bearings and transforms from rounding.
        const limit = Math.max(1, fullWidth - 4);
        if (!eq.display && !eq.view) {
            if (nativeInlineWidth(eq) <= limit) return;
        }
        mount(eq);
        let intrinsic = resetIntrinsic(eq);
        if (!(intrinsic.width > 0 && intrinsic.height > 0)) return;
        if (!eq.display && intrinsic.width <= limit) {
            unmount(eq); // wide inline equations become inline again in landscape.
            return;
        }
        let size = intrinsic;
        let scale = Math.min(1, limit / size.width);

        // At tiny sizes favor readable wrapping ONLY at KaTeX's preexisting top-level
        // breakpoints (each .katex-base is indivisible). No TeX rewriting, no bracket/fraction split.
        // Explicit aligned/matrix/long unbreakable groups still scale as a unit.
        if (scale < 0.62) {
            const html = eq.content.querySelector(".katex-html");
            const bases = html ? Array.from(html.children).filter(el => el.classList.contains("katex-base") || el.classList.contains("base")) : [];
            if (bases.length > 1 && !html.querySelector(".katex-tag")) {
                let largest = 0;
                for (const base of bases) largest = Math.max(largest, base.getBoundingClientRect().width, base.scrollWidth);
                const targetWidth = Math.min(intrinsic.width, Math.ceil(Math.max(limit, largest + 2, limit / 0.82)));
                if (targetWidth < intrinsic.width - 1) {
                    eq.content.classList.add("math-fit-wrap");
                    eq.content.style.width = targetWidth + "px";
                    const wrapped = measure(eq.content);
                    // A true wrap must gain height; otherwise scaling intrinsic is safer.
                    if (wrapped.height > intrinsic.height + 2 && wrapped.width < intrinsic.width - 1) {
                        size = wrapped;
                        scale = Math.min(1, limit / wrapped.width);
                    } else {
                        size = resetIntrinsic(eq);
                        scale = Math.min(1, limit / size.width);
                    }
                }
            }
        }
        const scaledWidth = size.width * scale;
        const scaledHeight = size.height * scale;
        eq.content.style.transform = "scale(" + scale + ")";
        eq.content.style.left = Math.max(2, (fullWidth - scaledWidth) / 2) + "px";
        // The child's transform doesn't affect flow. Reserve exactly the drawn height plus
        // breathing room, and contain the original (unscaled) overflow without scrolling.
        eq.view.style.height = Math.ceil(scaledHeight + 4) + "px";
        eq.view.dataset.scale = scale.toFixed(5);
        eq.view.dataset.wrap = String(eq.content.classList.contains("math-fit-wrap"));
    }
    let lastWidth = -1;
    function refit(force) {
        const width = availableWidth();
        if (width <= 4) return false;
        if (!force && width === lastWidth) return true;
        lastWidth = width;
        for (const table of tables) {
            const columns = table.tHead && table.tHead.rows[0] ? table.tHead.rows[0].cells.length : 1;
            const size = parseFloat(window.getComputedStyle(table).fontSize) || 16;
            table.classList.toggle("math-table-compact", table.dataset.compactLabels === "1" &&
                width / Math.max(columns, 1) < Math.max(65, size * 5.2));
        }
        for (const eq of equations) {
            // Table cells have their own fixed column width. Fit a wide formula within
            // that cell, never across neighboring columns or on top of another row.
            const localWidth = eq.region ? Math.floor(eq.region.clientWidth) : width;
            if (localWidth > 4) fit(eq, localWidth);
        }
        return true;
    }
    let queued = false;
    let pendingForce = false;
    function schedule(force) {
        pendingForce = pendingForce || force;
        if (queued) return;
        queued = true;
        const callback = function () {
            queued = false;
            const shouldForce = pendingForce; pendingForce = false;
            refit(shouldForce);
        };
        if (typeof requestAnimationFrame === "function") requestAnimationFrame(callback);
        else setTimeout(callback, 0);
    }
    // Native WebView asks for height from this function after the actual View width changes.
    // Refit synchronously at that point so Android does not reserve pre-transform height.
    window.__lumenMathFitHeight = function () {
        if ((!equations.length && !tables.length) || !refit(true)) return -1;
        return Math.ceil(answer.getBoundingClientRect().height);
    };
    refit(true);
    window.__lumenMathReady = equations.length > 0 || tables.length > 0;
    window.addEventListener("resize", function () { schedule(false); });
    if (typeof ResizeObserver === "function") {
        const observer = new ResizeObserver(function () { schedule(false); });
        observer.observe(answer);
    }
    if (document.fonts && document.fonts.ready) {
        document.fonts.ready.then(function () { refit(true); });
        if (typeof document.fonts.addEventListener === "function") document.fonts.addEventListener("loadingdone", function () { schedule(true); });
    }
})();
