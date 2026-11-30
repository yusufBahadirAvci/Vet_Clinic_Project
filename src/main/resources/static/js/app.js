// Behaviour for markup attributes, so templates need no inline onclick/onsubmit handlers.
//   <button data-print>                  prints the page
//   <form data-confirm="Are you sure?">  asks before the form is submitted
(function () {
    'use strict';

    document.addEventListener('click', function (event) {
        var target = event.target.closest('[data-print]');
        if (target) {
            window.print();
        }
    });

    document.addEventListener('submit', function (event) {
        var message = event.target.getAttribute && event.target.getAttribute('data-confirm');
        if (message && !window.confirm(message)) {
            event.preventDefault();
        }
    });
})();
