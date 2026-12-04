/* studio 前端交互：只做筛选，不引任何框架 */
(function () {
    var input = document.getElementById('chapter-filter');
    if (!input) {
        return;
    }

    var rows = Array.prototype.slice.call(document.querySelectorAll('.chapter-row'));
    var panels = Array.prototype.slice.call(document.querySelectorAll('main .panel'));
    var empty = document.getElementById('filter-empty');

    function apply() {
        var q = input.value.trim().toLowerCase();
        var visible = 0;

        rows.forEach(function (row) {
            var text = (row.getAttribute('data-title') || '').toLowerCase();
            var match = q === '' || text.indexOf(q) >= 0;
            row.classList.toggle('hidden', !match);
            if (match) {
                visible++;
            }
        });

        panels.forEach(function (panel) {
            if (!panel.querySelector('.chapter-row')) {
                return;
            }
            var any = panel.querySelector('.chapter-row:not(.hidden)');
            panel.classList.toggle('hidden', !any);
        });

        if (empty) {
            empty.classList.toggle('hidden', visible > 0 || rows.length === 0);
        }
    }

    input.addEventListener('input', apply);
    apply();
})();
