const fs = require('node:fs');
const path = require('node:path');

const root = __dirname;
const collection = JSON.parse(fs.readFileSync(path.join(root, 'WhatsApp_Booking_Demo.postman_collection.json'), 'utf8'));
const environment = JSON.parse(fs.readFileSync(path.join(root, 'WhatsApp_Booking_Demo.postman_environment.json'), 'utf8'));

if (collection.item.length !== 5) throw new Error('Expected five demo requests');
for (const item of collection.item) {
  for (const event of item.event || []) {
    new Function(event.script.exec.join('\n'));
  }
  const body = item.request.body;
  if (body?.mode === 'raw' && body.raw.startsWith('{"')) {
    JSON.parse(body.raw.replace(/{{[^}]+}}/g, 'placeholder'));
  }
}
if (environment.values.some(value => value.type === 'secret' && value.value)) {
  throw new Error('Exported demo environment contains a secret value');
}
console.log('Postman JSON, scripts, request bodies, and empty secret fields valid');
