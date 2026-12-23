//  Copyright (c) 2026 Amazon.com, Inc. or its affiliates. All Rights Reserved.
 
/**
 * Canonical Layout Solver
 *
 * A constraint-based layout algorithm that places, optimizes, and gap-fills
 * fragments on a grid. Portable across endpoints (Echo devices, mobile, web).
 *
 * Source: AmbientConversationReact/generic-solver-algorithm.ts (commit 1e68d3cc)
 *
 * Interface:
 *   LayoutSolver.solve(items, config) → { positions: [...], debugLog?: [...] }
 *
 *   items:  [{ id: string, type: string, relevancy: number }]
 *   config: {
 *     gridDimensions: { rows: number, columns: number },
 *     fragmentRules: { [type]: { minSize, maxSize?, anchor?, maxAspectRatio?, minAspectRatio? } },
 *     fragmentConstraints: { [type]: { enabled, max?, quantity?: { max } } },
 *     typeWeights: { [type]: number },
 *     typeDensity: { [type]: number },
 *     maxGridDensity: number,        // -1 = unlimited
 *     adjacencyWeight: number,       // default 50
 *     positionWeight: number,        // default 3
 *     gapPenaltyWeight: number,      // default 30
 *     maxGrowPasses?: number,        // default 20
 *     fillGapsMaxAttempts?: number,  // default 5
 *     scanVerticalReverse?: boolean,
 *     scanHorizontalReverse?: boolean,
 *     columnsFirst?: boolean,
 *     rowBias?: number,              // default = columns
 *     colBias?: number,              // default = 1
 *     maxItems?: number,
 *     debug?: boolean
 *   }
 *
 *   positions: [{ itemId: string, bounds: { x, y, width, height }, zIndex: number }]
 *
 * Pipeline:
 *  1. Filter / sort / cap fragments
 *  2. Anchor placement
 *  3. Cartesian placement (score = position − adjacency − gapPenalty)
 *  4. Pre-optimize shift (horizontal + vertical)
 *  5. Optimize (grow respecting maxSize AND aspect ratio)
 *  5b. Reposition (with revert if no improvement)
 *  5c. Re-center (center-anchored fragments grouped and centered)
 *  6. Fill gaps
 *  7. Trim overgrown
 *  8. Collision repair
 *  9. Optimize again
 * 10. Bounds clamp
 */
var LayoutSolver = (function () {
  "use strict";
 
  var layoutFn = (function layout(input, config) {
    var items = input.items || [];
    var gd = config.gridDimensions;
    var rows = gd.rows;
    var cols = gd.columns;
    var rules = config.fragmentRules || {};
    var constraints = config.fragmentConstraints || {};
    var maxItems = config.maxItems;
    var typeWeights = config.typeWeights || {};
    var adjacencyWeight = config.adjacencyWeight != null ? config.adjacencyWeight : 50;
    var positionWeight = config.positionWeight != null ? config.positionWeight : 3;
    var gapPenaltyWeight = config.gapPenaltyWeight != null ? config.gapPenaltyWeight : 30;
    var maxGrowPasses = config.maxGrowPasses != null ? config.maxGrowPasses : 20;
    var fillGapsMaxAttempts = config.fillGapsMaxAttempts != null ? config.fillGapsMaxAttempts : 5;
    var scanVR = !!config.scanVerticalReverse;
    var scanHR = !!config.scanHorizontalReverse;
    var colsFirst = !!config.columnsFirst;
    var typeDensity = config.typeDensity || {};
    var maxGridDensity = config.maxGridDensity != null ? config.maxGridDensity : -1;
    var debug = !!config.debug;
    var debugLog = [];
 
    /* ── helpers ─────────────────────────────────────────────── */
 
    function log(msg) {
        if (debug) debugLog.push(msg);
    }
 
    function getDensity(cardType) {
        return typeDensity[cardType] != null ? typeDensity[cardType] : 0.5;
    }
 
    function clamp(v, lo, hi) { return v < lo ? lo : v > hi ? hi : v; }
 
    function makeGrid() {
        var g = [];
        for (var r = 0; r < rows; r++) {
            g[r] = [];
            for (var c = 0; c < cols; c++) g[r][c] = null;
        }
        return g;
    }
 
    function stamp(grid, p) {
        for (var r = p.row; r < p.row + p.rowSpan; r++)
            for (var c = p.column; c < p.column + p.columnSpan; c++)
                if (r >= 0 && r < rows && c >= 0 && c < cols) grid[r][c] = p.id;
    }
 
    function clear(grid, p) {
        for (var r = p.row; r < p.row + p.rowSpan; r++)
            for (var c = p.column; c < p.column + p.columnSpan; c++)
                if (r >= 0 && r < rows && c >= 0 && c < cols && grid[r][c] === p.id) grid[r][c] = null;
    }
 
    function fits(grid, row, col, rs, cs, selfId) {
        if (row < 0 || col < 0 || row + rs > rows || col + cs > cols) return false;
        for (var r = row; r < row + rs; r++)
            for (var c = col; c < col + cs; c++)
                if (grid[r][c] !== null && grid[r][c] !== selfId) return false;
        return true;
    }
 
    function countEmpty(grid) {
        var n = 0;
        for (var r = 0; r < rows; r++)
            for (var c = 0; c < cols; c++)
                if (grid[r][c] === null) n++;
        return n;
    }
 
    function ruleFor(type) { return rules[type] || { minSize: { columns: 2, rows: 2 } }; }
 
    function respectsAR(type, w, h) {
        var rule = ruleFor(type);
        var ratio = w / h;
        if (rule.maxAspectRatio != null && ratio > rule.maxAspectRatio) return false;
        if (rule.minAspectRatio != null && ratio < rule.minAspectRatio) return false;
        return true;
    }
 
    function maxW(type) {
        var rule = ruleFor(type);
        return (rule.maxSize && rule.maxSize.columns) ? rule.maxSize.columns : cols;
    }
    function maxH(type) {
        var rule = ruleFor(type);
        return (rule.maxSize && rule.maxSize.rows) ? rule.maxSize.rows : rows;
    }
 
    /* ── 1. filter / sort / cap ─────────────────────────────── */
 
    var filtered = [];
    var typeCounts = {};
    for (var i = 0; i < items.length; i++) {
        var it = items[i];
        var ct = it.type || 'unknown';
        var con = constraints[ct];
        if (con && con.enabled === false) continue;
        var cnt = typeCounts[ct] || 0;
        var maxQty = con ? (con.max != null ? con.max : (con.quantity && con.quantity.max != null ? con.quantity.max : null)) : null;
        if (maxQty != null && cnt >= maxQty) continue;
        typeCounts[ct] = cnt + 1;
        filtered.push({ id: it.id, cardType: ct, relevancy: it.relevancy || 0 });
    }
 
    filtered.sort(function (a, b) {
        var wa = typeWeights[a.cardType] != null ? typeWeights[a.cardType] : 0.5;
        var wb = typeWeights[b.cardType] != null ? typeWeights[b.cardType] : 0.5;
        if (wb !== wa) return wb - wa;
        return (b.relevancy || 0) - (a.relevancy || 0);
    });
 
    if (maxItems && filtered.length > maxItems) filtered.length = maxItems;
 
    /* ── build placements ───────────────────────────────────── */
 
    var placements = [];
    for (var i = 0; i < filtered.length; i++) {
        var f = filtered[i];
        var rule = ruleFor(f.cardType);
        placements.push({
            id: f.id,
            cardType: f.cardType,
            row: 0,
            column: 0,
            rowSpan: rule.minSize.rows,
            columnSpan: rule.minSize.columns,
            placed: false,
            priority: i,
        });
    }
 
    var grid = makeGrid();
 
    /* ── 2. anchor placement ────────────────────────────────── */
 
    function anchorRanges(anchor, minW, minH) {
        var xr, yr;
        switch (anchor) {
            case 'left-top':
                xr = [0]; yr = []; for (var y = 0; y < rows; y++) yr.push(y); break;
            case 'left':
                xr = [0]; yr = []; for (var y = 0; y < rows; y++) yr.push(y); break;
            case 'left-bottom':
                xr = [0]; yr = []; for (var y = rows - 1; y >= 0; y--) yr.push(y); break;
            case 'right':
                xr = [cols - minW]; yr = []; for (var y = 0; y < rows; y++) yr.push(y); break;
            case 'right-top':
                xr = []; for (var x = cols - minW; x >= 0; x--) xr.push(x);
                yr = []; for (var y = 0; y < rows; y++) yr.push(y); break;
            case 'right-bottom':
                xr = [cols - minW]; yr = []; for (var y = rows - 1; y >= 0; y--) yr.push(y); break;
            case 'top':
                xr = []; for (var x = 0; x < cols; x++) xr.push(x);
                yr = [0]; break;
            case 'bottom':
                xr = []; for (var x = 0; x < cols; x++) xr.push(x);
                yr = [rows - minH]; break;
            case 'center':
                var cx = Math.floor((cols - minW) / 2);
                var cy = Math.floor((rows - minH) / 2);
                xr = [cx]; yr = [cy]; break;
            case 'center-left':
                var cx = Math.floor((cols - minW) / 4);
                var cy = Math.floor((rows - minH) / 2);
                xr = [cx]; yr = [cy]; break;
            case 'center-left-bottom':
                var cx = Math.floor((cols - minW) / 4);
                xr = [cx]; yr = []; for (var y = rows - 1; y >= 0; y--) yr.push(y); break;
            case 'center-bottom':
                var cx = Math.floor((cols - minW) / 2);
                xr = [cx]; yr = []; for (var y = rows - 1; y >= 0; y--) yr.push(y); break;
            default:
                return null;
        }
        return { xRange: xr, yRange: yr };
    }
 
    for (var i = 0; i < placements.length; i++) {
        var p = placements[i];
        var rule = ruleFor(p.cardType);
        if (!rule.anchor) continue;
        var ranges = anchorRanges(rule.anchor, p.columnSpan, p.rowSpan);
        if (!ranges) continue;
        var done = false;
        for (var xi = 0; xi < ranges.xRange.length && !done; xi++) {
            for (var yi = 0; yi < ranges.yRange.length && !done; yi++) {
                var ax = ranges.xRange[xi];
                var ay = ranges.yRange[yi];
                if (fits(grid, ay, ax, p.rowSpan, p.columnSpan, p.id)) {
                    p.row = ay;
                    p.column = ax;
                    p.placed = true;
                    stamp(grid, p);
                    done = true;
                }
            }
        }
    }
 
    /* ── 3. cartesian placement ─────────────────────────────── */
 
    function adjacencyScore(grid, row, col, rs, cs) {
        var score = 0;
        for (var r = row; r < row + rs; r++) {
            if (col > 0 && grid[r][col - 1] !== null) score++;
            if (col + cs < cols && grid[r][col + cs] !== null) score++;
        }
        for (var c = col; c < col + cs; c++) {
            if (row > 0 && grid[row - 1][c] !== null) score++;
            if (row + rs < rows && grid[row + rs][c] !== null) score++;
        }
        return score;
    }
 
    function gapPenalty(grid, row, col, rs, cs, selfId) {
        var penalty = 0;
        if (col > 1) {
            for (var r = row; r < row + rs; r++) {
                if (grid[r][col - 1] === null && grid[r][col - 2] !== null && grid[r][col - 2] !== selfId) {
                    penalty++; break;
                }
            }
        }
        if (row > 1) {
            for (var c = col; c < col + cs; c++) {
                if (grid[row - 1][c] === null && grid[row - 2][c] !== null && grid[row - 2][c] !== selfId) {
                    penalty++; break;
                }
            }
        }
        if (col + cs < cols - 1) {
            for (var r = row; r < row + rs; r++) {
                if (grid[r][col + cs] === null && grid[r][col + cs + 1] !== null && grid[r][col + cs + 1] !== selfId) {
                    penalty++; break;
                }
            }
        }
        if (row + rs < rows - 1) {
            for (var c2 = col; c2 < col + cs; c2++) {
                if (grid[row + rs][c2] === null && grid[row + rs + 1][c2] !== null && grid[row + rs + 1][c2] !== selfId) {
                    penalty++; break;
                }
            }
        }
        return penalty;
    }
 
    function scanOrder(maxR, maxC) {
        var positions = [];
        if (colsFirst) {
            for (var c = 0; c < maxC; c++)
                for (var r = 0; r < maxR; r++)
                    positions.push({ r: r, c: c });
        } else {
            for (var r = 0; r < maxR; r++)
                for (var c = 0; c < maxC; c++)
                    positions.push({ r: r, c: c });
        }
        if (scanVR) {
            positions.sort(function(a, b) {
                if (colsFirst) return a.c !== b.c ? a.c - b.c : b.r - a.r;
                return a.r !== b.r ? a.r - b.r : a.c - b.c;
            });
            var reversed = [];
            if (colsFirst) {
                for (var c = 0; c < maxC; c++) {
                    var col_positions = [];
                    for (var idx = 0; idx < positions.length; idx++)
                        if (positions[idx].c === c) col_positions.push(positions[idx]);
                    col_positions.reverse();
                    for (var idx = 0; idx < col_positions.length; idx++) reversed.push(col_positions[idx]);
                }
                positions = reversed;
            } else {
                for (var r = 0; r < maxR; r++) {
                    var row_positions = [];
                    for (var idx = 0; idx < positions.length; idx++)
                        if (positions[idx].r === r) row_positions.push(positions[idx]);
                    row_positions.reverse();
                    for (var idx = 0; idx < row_positions.length; idx++) reversed.push(row_positions[idx]);
                }
                positions = reversed;
            }
        }
        if (scanHR) {
            positions.reverse();
        }
        return positions;
    }
 
    var currentDensity = 0;
    for (var i = 0; i < placements.length; i++) {
        if (placements[i].placed) currentDensity += getDensity(placements[i].cardType);
    }
 
    for (var i = 0; i < placements.length; i++) {
        var p = placements[i];
        if (p.placed) continue;
        var fragDensity = getDensity(p.cardType);
        if (maxGridDensity > 0 && currentDensity + fragDensity > maxGridDensity) continue;
        var bestScore = -Infinity;
        var bestR = -1, bestC = -1;
        var order = scanOrder(rows - p.rowSpan + 1, cols - p.columnSpan + 1);
        for (var si = 0; si < order.length; si++) {
            var sr = order[si].r;
            var sc = order[si].c;
            if (!fits(grid, sr, sc, p.rowSpan, p.columnSpan, p.id)) continue;
            var posScore = positionWeight * ((rows - sr) * (config.rowBias != null ? config.rowBias : cols) + (cols - sc) * (config.colBias != null ? config.colBias : 1));
            var adjScore = adjacencyWeight * adjacencyScore(grid, sr, sc, p.rowSpan, p.columnSpan);
            var gapScore = gapPenaltyWeight * gapPenalty(grid, sr, sc, p.rowSpan, p.columnSpan, p.id);
            var score = posScore - adjScore - gapScore;
            if (score > bestScore) {
                bestScore = score;
                bestR = sr;
                bestC = sc;
            }
        }
        if (bestR >= 0) {
            p.row = bestR;
            p.column = bestC;
            p.placed = true;
            stamp(grid, p);
            currentDensity += fragDensity;
        }
    }
 
    /* ── 4. pre-optimize shift (horizontal + vertical) ──────── */
 
    var placed = [];
    for (var i = 0; i < placements.length; i++) if (placements[i].placed) placed.push(placements[i]);
    placed.sort(function(a, b) { return b.priority - a.priority; });
 
    for (var i = 0; i < placed.length; i++) {
        var p = placed[i];
        var pRule = ruleFor(p.cardType);
        if (pRule.anchor) continue;
 
        // Horizontal shift: move right if a higher-priority neighbor to the left can grow
        var hasGrowableLeft = false;
        for (var j = 0; j < placed.length; j++) {
            var other = placed[j];
            if (!other.placed || other.priority >= p.priority) continue;
            if (other.column + other.columnSpan !== p.column) continue;
            if (other.row >= p.row + p.rowSpan || other.row + other.rowSpan <= p.row) continue;
            var otherMw = maxW(other.cardType);
            if (other.columnSpan < otherMw) { hasGrowableLeft = true; break; }
        }
        if (hasGrowableLeft) {
            clear(grid, p);
            for (var shift = cols - p.columnSpan; shift > p.column; shift--) {
                if (fits(grid, p.row, shift, p.rowSpan, p.columnSpan, p.id)) {
                    p.column = shift;
                    break;
                }
            }
            stamp(grid, p);
        }
 
        // Vertical shift: move down if a higher-priority neighbor above can grow
        var hasGrowableAbove = false;
        for (var j = 0; j < placed.length; j++) {
            var other = placed[j];
            if (!other.placed || other.priority >= p.priority) continue;
            if (other.row + other.rowSpan !== p.row) continue;
            if (other.column >= p.column + p.columnSpan || other.column + other.columnSpan <= p.column) continue;
            var otherMh = maxH(other.cardType);
            if (other.rowSpan < otherMh) { hasGrowableAbove = true; break; }
        }
        if (hasGrowableAbove) {
            clear(grid, p);
            for (var shift = rows - p.rowSpan; shift > p.row; shift--) {
                if (fits(grid, shift, p.column, p.rowSpan, p.columnSpan, p.id)) {
                    p.row = shift;
                    break;
                }
            }
            stamp(grid, p);
        }
    }
 
    /* ── 5. optimize (grow) ─────────────────────────────────── */
 
    function optimize(grid, placements) {
        for (var pass = 0; pass < maxGrowPasses; pass++) {
            var changed = false;
            for (var i = 0; i < placements.length; i++) {
                var p = placements[i];
                if (!p.placed) continue;
                var mw = maxW(p.cardType);
                var mh = maxH(p.cardType);
                if (p.rowSpan < mh && p.row + p.rowSpan < rows) {
                    var newH = p.rowSpan + 1;
                    if (respectsAR(p.cardType, p.columnSpan, newH) &&
                        fits(grid, p.row + p.rowSpan, p.column, 1, p.columnSpan, p.id)) {
                        clear(grid, p); p.rowSpan = newH; stamp(grid, p); changed = true;
                    }
                }
                if (p.rowSpan < mh && p.row > 0) {
                    var newH = p.rowSpan + 1;
                    if (respectsAR(p.cardType, p.columnSpan, newH) &&
                        fits(grid, p.row - 1, p.column, 1, p.columnSpan, p.id)) {
                        clear(grid, p); p.row--; p.rowSpan = newH; stamp(grid, p); changed = true;
                    }
                }
                if (p.columnSpan < mw && p.column + p.columnSpan < cols) {
                    var newW = p.columnSpan + 1;
                    if (respectsAR(p.cardType, newW, p.rowSpan) &&
                        fits(grid, p.row, p.column + p.columnSpan, p.rowSpan, 1, p.id)) {
                        clear(grid, p); p.columnSpan = newW; stamp(grid, p); changed = true;
                    }
                }
                if (p.columnSpan < mw && p.column > 0) {
                    var newW = p.columnSpan + 1;
                    if (respectsAR(p.cardType, newW, p.rowSpan) &&
                        fits(grid, p.row, p.column - 1, p.rowSpan, 1, p.id)) {
                        clear(grid, p); p.column--; p.columnSpan = newW; stamp(grid, p); changed = true;
                    }
                }
            }
            if (!changed) break;
        }
    }
 
    optimize(grid, placements);
 
    /* ── 5b. reposition to reduce gaps (with revert) ────────── */
 
    var emptyCount = countEmpty(grid);
    if (emptyCount > 0) {
        var emptyBefore = emptyCount;
        var savedState = [];
        for (var si = 0; si < placements.length; si++) {
            var sp = placements[si];
            savedState.push({ col: sp.column, row: sp.row, cs: sp.columnSpan, rs: sp.rowSpan });
        }
        var savedGrid = makeGrid();
        for (var sr = 0; sr < rows; sr++)
            for (var sc = 0; sc < cols; sc++)
                savedGrid[sr][sc] = grid[sr][sc];
 
        for (var ri = 0; ri < placements.length; ri++) {
            var rp = placements[ri];
            if (!rp.placed) continue;
            var rpRule = ruleFor(rp.cardType);
            if (rpRule.anchor) continue;
            var origCol = rp.column, origRow = rp.row;
            var origCS = rp.columnSpan, origRS = rp.rowSpan;
            clear(grid, rp);
            var bestScore = -1;
            var bestCol = -1, bestRow = -1;
            var minCS = rpRule.minSize ? rpRule.minSize.columns : 3;
            var minRS = rpRule.minSize ? rpRule.minSize.rows : 3;
            for (var tr = 0; tr <= rows - minRS; tr++) {
                for (var tc = 0; tc <= cols - minCS; tc++) {
                    if (!fits(grid, tr, tc, minRS, minCS, rp.id)) continue;
                    var adjEmpty = 0;
                    for (var er = tr; er < tr + minRS; er++) {
                        if (tc > 0 && grid[er][tc - 1] === null) adjEmpty++;
                        if (tc + minCS < cols && grid[er][tc + minCS] === null) adjEmpty++;
                    }
                    for (var ec = tc; ec < tc + minCS; ec++) {
                        if (tr > 0 && grid[tr - 1][ec] === null) adjEmpty++;
                        if (tr + minRS < rows && grid[tr + minRS][ec] === null) adjEmpty++;
                    }
                    if (adjEmpty > bestScore) {
                        bestScore = adjEmpty;
                        bestCol = tc;
                        bestRow = tr;
                    }
                }
            }
            if (bestCol >= 0 && (bestCol !== origCol || bestRow !== origRow)) {
                rp.column = bestCol; rp.row = bestRow;
                rp.columnSpan = minCS; rp.rowSpan = minRS;
                stamp(grid, rp);
            } else {
                rp.column = origCol; rp.row = origRow;
                rp.columnSpan = origCS; rp.rowSpan = origRS;
                stamp(grid, rp);
            }
        }
        optimize(grid, placements);
 
        // Revert if reposition didn't reduce empty cells
        var emptyAfter = countEmpty(grid);
        if (emptyAfter >= emptyBefore) {
            for (var si = 0; si < placements.length; si++) {
                clear(grid, placements[si]);
                placements[si].column = savedState[si].col;
                placements[si].row = savedState[si].row;
                placements[si].columnSpan = savedState[si].cs;
                placements[si].rowSpan = savedState[si].rs;
                if (placements[si].placed) stamp(grid, placements[si]);
            }
        }
    }
 
    /* ── 5c. re-center anchored fragments after growth ─────── */
 
    var centerGroup = [];
    for (var ci = 0; ci < placements.length; ci++) {
        var cp = placements[ci];
        if (!cp.placed) continue;
        var cpRule = ruleFor(cp.cardType);
        if (!cpRule.anchor) continue;
        if (cpRule.anchor.indexOf('center') >= 0) {
            centerGroup.push(cp);
        }
    }
 
    if (centerGroup.length > 0) {
        centerGroup.sort(function(a, b) { return a.priority - b.priority; });
 
        var totalH = 0;
        for (var ci = 0; ci < centerGroup.length; ci++) totalH += centerGroup[ci].rowSpan;
 
        // Shrink if group overflows grid (lowest priority shrinks first)
        if (totalH > rows) {
            var shrinkOrder = centerGroup.slice().sort(function(a, b) { return b.priority - a.priority; });
            for (var si = 0; si < shrinkOrder.length && totalH > rows; si++) {
                var sf = shrinkOrder[si];
                var sfRule = ruleFor(sf.cardType);
                var sfMinH = sfRule.minSize ? sfRule.minSize.rows : 1;
                while (sf.rowSpan > sfMinH && totalH > rows) {
                    clear(grid, sf);
                    sf.rowSpan--;
                    stamp(grid, sf);
                    totalH--;
                }
            }
        }
 
        // Recalculate total after shrinking
        totalH = 0;
        for (var ci = 0; ci < centerGroup.length; ci++) totalH += centerGroup[ci].rowSpan;
 
        // Center the group vertically
        var groupStartRow = Math.floor((rows - totalH) / 2);
        if (groupStartRow < 0) groupStartRow = 0;
 
        // Clear all center fragments from grid
        for (var ci = 0; ci < centerGroup.length; ci++) clear(grid, centerGroup[ci]);
 
        // Place them stacked, centered horizontally and vertically
        var currentRow = groupStartRow;
        for (var ci = 0; ci < centerGroup.length; ci++) {
            var cp = centerGroup[ci];
            var cpAnchor = ruleFor(cp.cardType).anchor || 'center';
            var targetCol = cpAnchor.indexOf('center-left') >= 0
                ? Math.floor((cols - cp.columnSpan) / 4)
                : Math.floor((cols - cp.columnSpan) / 2);
            cp.column = targetCol;
            cp.row = currentRow;
            stamp(grid, cp);
            currentRow += cp.rowSpan;
        }
    }
 
    /* ── 6. fill gaps ───────────────────────────────────────── */
 
    function fillGaps(grid, placements) {
        for (var attempt = 0; attempt < fillGapsMaxAttempts; attempt++) {
            if (countEmpty(grid) === 0) break;
            var filled = false;
            for (var r = 0; r < rows; r++) {
                for (var c = 0; c < cols; c++) {
                    if (grid[r][c] !== null) continue;
                    var neighbors = [];
                    if (r > 0 && grid[r-1][c] !== null) neighbors.push(grid[r-1][c]);
                    if (r < rows-1 && grid[r+1][c] !== null) neighbors.push(grid[r+1][c]);
                    if (c > 0 && grid[r][c-1] !== null) neighbors.push(grid[r][c-1]);
                    if (c < cols-1 && grid[r][c+1] !== null) neighbors.push(grid[r][c+1]);
                    for (var ni = 0; ni < neighbors.length; ni++) {
                        var nid = neighbors[ni];
                        var np = null;
                        for (var pi = 0; pi < placements.length; pi++) {
                            if (placements[pi].id === nid) { np = placements[pi]; break; }
                        }
                        if (!np || !np.placed) continue;
                        var mw = maxW(np.cardType);
                        var mh = maxH(np.cardType);
                        if (r === np.row + np.rowSpan && c >= np.column && c < np.column + np.columnSpan) {
                            var newH = np.rowSpan + 1;
                            if (newH <= mh && respectsAR(np.cardType, np.columnSpan, newH) &&
                                fits(grid, np.row + np.rowSpan, np.column, 1, np.columnSpan, np.id)) {
                                clear(grid, np); np.rowSpan = newH; stamp(grid, np); filled = true; break;
                            }
                        }
                        if (c === np.column + np.columnSpan && r >= np.row && r < np.row + np.rowSpan) {
                            var newW = np.columnSpan + 1;
                            if (newW <= mw && respectsAR(np.cardType, newW, np.rowSpan) &&
                                fits(grid, np.row, np.column + np.columnSpan, np.rowSpan, 1, np.id)) {
                                clear(grid, np); np.columnSpan = newW; stamp(grid, np); filled = true; break;
                            }
                        }
                        if (r === np.row - 1 && c >= np.column && c < np.column + np.columnSpan) {
                            var newH = np.rowSpan + 1;
                            if (newH <= mh && respectsAR(np.cardType, np.columnSpan, newH) &&
                                fits(grid, np.row - 1, np.column, 1, np.columnSpan, np.id)) {
                                clear(grid, np); np.row--; np.rowSpan = newH; stamp(grid, np); filled = true; break;
                            }
                        }
                        if (c === np.column - 1 && r >= np.row && r < np.row + np.rowSpan) {
                            var newW = np.columnSpan + 1;
                            if (newW <= mw && respectsAR(np.cardType, newW, np.rowSpan) &&
                                fits(grid, np.row, np.column - 1, np.rowSpan, 1, np.id)) {
                                clear(grid, np); np.column--; np.columnSpan = newW; stamp(grid, np); filled = true; break;
                            }
                        }
                    }
                    if (filled) break;
                }
                if (filled) break;
            }
            if (!filled) break;
        }
    }
 
    fillGaps(grid, placements);
 
    /* ── 7. trim overgrown ──────────────────────────────────── */
 
    for (var i = 0; i < placements.length; i++) {
        var p = placements[i];
        if (!p.placed) continue;
        var mw = maxW(p.cardType);
        var mh = maxH(p.cardType);
        while (p.columnSpan > mw) { clear(grid, p); p.columnSpan--; stamp(grid, p); }
        while (p.rowSpan > mh) { clear(grid, p); p.rowSpan--; stamp(grid, p); }
    }
 
    /* ── 8. collision repair ────────────────────────────────── */
 
    function repairCollisions(grid, placements) {
        grid = makeGrid();
        for (var i = 0; i < placements.length; i++) {
            var p = placements[i];
            if (!p.placed) continue;
            var collision = false;
            for (var r = p.row; r < p.row + p.rowSpan; r++) {
                for (var c = p.column; c < p.column + p.columnSpan; c++) {
                    if (r >= 0 && r < rows && c >= 0 && c < cols && grid[r][c] !== null && grid[r][c] !== p.id) {
                        collision = true; break;
                    }
                }
                if (collision) break;
            }
            if (collision) {
                var rule = ruleFor(p.cardType);
                p.rowSpan = rule.minSize.rows;
                p.columnSpan = rule.minSize.columns;
                var rePlaced = false;
                for (var r = 0; r < rows && !rePlaced; r++) {
                    for (var c = 0; c < cols && !rePlaced; c++) {
                        if (fits(grid, r, c, p.rowSpan, p.columnSpan, p.id)) {
                            p.row = r; p.column = c; stamp(grid, p); rePlaced = true;
                        }
                    }
                }
                if (!rePlaced) p.placed = false;
            } else {
                stamp(grid, p);
            }
        }
        return grid;
    }
 
    grid = repairCollisions(grid, placements);
 
    /* ── 9. optimize again ──────────────────────────────────── */
 
    optimize(grid, placements);
 
    /* ── 10. bounds clamp ───────────────────────────────────── */
 
    for (var i = 0; i < placements.length; i++) {
        var p = placements[i];
        if (!p.placed) continue;
        p.row = clamp(p.row, 0, rows - 1);
        p.column = clamp(p.column, 0, cols - 1);
        if (p.row + p.rowSpan > rows) p.rowSpan = rows - p.row;
        if (p.column + p.columnSpan > cols) p.columnSpan = cols - p.column;
    }
 
    /* ── build output ───────────────────────────────────────── */
 
    var positions = [];
    for (var i = 0; i < placements.length; i++) {
        var p = placements[i];
        if (!p.placed) continue;
        positions.push({
            itemId: p.id,
            bounds: {
                x: p.column,
                y: p.row,
                width: p.columnSpan,
                height: p.rowSpan,
            },
            zIndex: i,
        });
    }
 
    return { positions: positions, debugLog: debug ? debugLog : undefined };
})
;
 
  /**
   * Resolve rank-based types for items that share the same type.
   * Assigns 'primary', 'secondary', 'tertiary' based on relevancy (descending),
   * using input order as tiebreaker. Max 4 items ranked.
   *
   * Only remaps items whose type matches a single shared type (e.g., all 'generic').
   * Items with distinct types are left unchanged.
   *
   * @param {Array} items - Array of { id: string, type: string, relevancy: number }
   * @returns {Array} New array with types remapped to primary/secondary/tertiary
   */
  function resolveRanks(items) {
    if (!items || items.length === 0) return items;
 
    // Check if all items share the same type
    var firstType = items[0].type;
    var allSame = true;
    for (var i = 1; i < items.length; i++) {
      if (items[i].type !== firstType) { allSame = false; break; }
    }
    if (!allSame) return items;
 
    // Sort by relevancy descending, preserving input order as tiebreaker
    var indexed = [];
    for (var i = 0; i < items.length; i++) {
      indexed.push({ idx: i, item: items[i] });
    }
    indexed.sort(function(a, b) {
      var diff = (b.item.relevancy || 0) - (a.item.relevancy || 0);
      if (diff !== 0) return diff;
      return a.idx - b.idx; // input order as tiebreaker
    });
 
    // Assign rank-based types based on total count
    var rankTypes;
    switch (items.length) {
      case 1: rankTypes = ['primary']; break;
      case 2: rankTypes = ['primary', 'primary']; break;
      case 3: rankTypes = ['primary', 'tertiary', 'tertiary']; break;
      default: rankTypes = ['primary', 'secondary', 'tertiary', 'tertiary']; break;
    }
    var result = [];
    for (var i = 0; i < items.length; i++) {
      result.push({ id: items[i].id, type: items[i].type, relevancy: items[i].relevancy });
    }
    for (var r = 0; r < indexed.length && r < 4; r++) {
      result[indexed[r].idx].type = rankTypes[r];
    }
 
    return result;
  }
 
  /**
   * Solve layout for the given items and config.
   *
   * @param {Array} items - Array of { id: string, type: string, relevancy: number }
   * @param {Object} config - Solver configuration (gridDimensions, fragmentRules, etc.)
   * @returns {{ positions: Array, debugLog?: Array }}
   */
  function solve(items, config) {
    return layoutFn({ items: items }, config);
  }
 
  return { solve: solve, resolveRanks: resolveRanks };
})();