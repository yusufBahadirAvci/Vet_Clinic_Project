// "Send a new code" button on the verify page: disabled until the countdown reaches 0.
// The server renders the remaining seconds into data-wait-seconds (it is 0 when a new code may be requested).
(function () {
    'use strict';

    var button = document.getElementById('resend-button');
    if (!button) {
        return;
    }

    var baseLabel = button.textContent.trim();
    var remaining = parseInt(button.getAttribute('data-wait-seconds'), 10);
    if (isNaN(remaining) || remaining <= 0) {
        return;
    }

    // Long waits (for example the one-hour limit) are shown in minutes, short ones in seconds.
    function format(seconds) {
        return seconds > 60 ? Math.ceil(seconds / 60) + ' min' : seconds + ' s';
    }

    function render() {
        if (remaining > 0) {
            button.disabled = true;
            button.textContent = baseLabel + ' (' + format(remaining) + ')';
        } else {
            button.disabled = false;
            button.textContent = baseLabel;
        }
    }

    render();
    var timer = setInterval(function () {
        remaining -= 1;
        render();
        if (remaining <= 0) {
            clearInterval(timer);
        }
    }, 1000);
})();
