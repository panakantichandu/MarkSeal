// Sign-in page: a button to show the typed password, and a Caps Lock warning.
// The button starts hidden, so without JavaScript the form is a plain form.
const password = document.getElementById('password');
const toggle = document.getElementById('show-password');
const caps = document.getElementById('caps-lock');

toggle.hidden = false;
toggle.addEventListener('click', () => {
  const show = password.type === 'password';
  password.type = show ? 'text' : 'password';
  toggle.textContent = show ? 'Hide' : 'Show';
  toggle.setAttribute('aria-label', show ? 'Hide password' : 'Show password');
  password.focus();
});

// Never leave the password readable (or offered as form history) once the form is sent.
password.form.addEventListener('submit', () => { password.type = 'password'; });

for (const type of ['keydown', 'keyup']) {
  password.addEventListener(type, (event) => {
    caps.hidden = !event.getModifierState?.('CapsLock');
  });
}
password.addEventListener('blur', () => { caps.hidden = true; });
