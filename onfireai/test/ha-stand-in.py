"""A stand-in for Home Assistant, for testing ON-FireAI without a house of one's own.

It plays a small home: areas on two floors, aliases, a light named like its area, a lock,
a garage door, an open window, a light that does not react, one light not exposed to
voice assistants, a doorbell with a camera beside it and two to-do lists. It answers what
ON-FireAI uses:

  GET  /api/states, /api/states/<id>
  GET  /api/camera_proxy/<camera> (a picture that changes each time)
  GET  /api/websocket             (the live connection: auth, subscribe_entities, ping)
  POST /api/template              (the areas and floors of all entities)
  POST /api/services/<d>/<s>      (changes the state, logs the call; todo.get_items with
                                   ?return_response answers the items)
  POST /api/mcp/assist            (MCP, Streamable HTTP: GetLiveContext, HassTurnOn/Off,
                                   HassLightSet)
  POST /test/ring                 (rings the doorbell, for the test)

Nothing it does reaches a real device. Every call is printed to stderr.

  python3 ha-stand-in.py [port] [--en]   (default 8768, only on 127.0.0.1; --en: in English)
  adb reverse tcp:8768 tcp:8768
  ON-FireAI settings: Home Assistant http://127.0.0.1:8768, token: test
  curl -X POST -H 'Authorization: Bearer test' http://127.0.0.1:8768/test/ring
"""
import base64
import datetime
import hashlib
import json
import struct
import sys
import threading
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

FLOORS = {'Wohnzimmer': 'Erdgeschoss', 'Küche': 'Erdgeschoss', 'Flur': 'Erdgeschoss',
          'Schlafzimmer': 'Obergeschoss', 'Garage': ''}

# entity id: [state, attributes, area, aliases, exposed]
STATES = {
    'light.wohnzimmer_decke': ['off', {'friendly_name': 'Deckenlampe',
                                       'supported_color_modes': ['brightness']},
                               'Wohnzimmer', ['Großes Licht'], True],
    'light.wohnzimmer_steh': ['on', {'friendly_name': 'Stehlampe', 'brightness': 128,
                                     'supported_color_modes': ['hs', 'color_temp']},
                              'Wohnzimmer', [], True],
    'light.kueche': ['on', {'friendly_name': 'Küche', 'brightness': 200,
                            'supported_color_modes': ['brightness']}, 'Küche', [], True],
    'light.schlafzimmer': ['off', {'friendly_name': 'Schlafzimmer Licht',
                                   'supported_color_modes': ['color_temp']},
                           'Schlafzimmer', [], True],
    # Does not react: stays off whatever is called.
    'light.flur': ['off', {'friendly_name': 'Flurlicht', 'supported_color_modes': ['onoff']},
                   'Flur', [], True],
    # Not exposed to voice assistants.
    'light.keller': ['off', {'friendly_name': 'Kellerlicht'}, '', [], False],
    'climate.wohnzimmer': ['heat', {'friendly_name': 'Heizung Wohnzimmer',
                                    'current_temperature': 20.5, 'temperature': 21,
                                    'hvac_modes': ['off', 'heat']}, 'Wohnzimmer', [], True],
    'climate.schlafzimmer': ['heat', {'friendly_name': 'Heizung Schlafzimmer',
                                      'current_temperature': 18.0, 'temperature': 18,
                                      'hvac_modes': ['off', 'heat']}, 'Schlafzimmer', [], True],
    'cover.wohnzimmer_rollo': ['open', {'friendly_name': 'Rollo Wohnzimmer',
                                        'device_class': 'shutter', 'current_position': 100},
                               'Wohnzimmer', [], True],
    'cover.garagentor': ['closed', {'friendly_name': 'Garagentor', 'device_class': 'garage'},
                         'Garage', [], True],
    'lock.haustuer': ['locked', {'friendly_name': 'Haustür'}, 'Flur', [], True],
    'binary_sensor.fenster_kueche': ['on', {'friendly_name': 'Fenster Küche',
                                            'device_class': 'window'}, 'Küche', [], True],
    'binary_sensor.fenster_schlafzimmer': ['off', {'friendly_name': 'Fenster Schlafzimmer',
                                                   'device_class': 'window'},
                                           'Schlafzimmer', [], True],
    'sensor.aussen': ['3.2', {'friendly_name': 'Außentemperatur', 'device_class': 'temperature',
                              'unit_of_measurement': '°C'}, '', [], True],
    'media_player.kueche': ['playing', {'friendly_name': 'Küchenradio', 'volume_level': 0.3,
                                        'media_title': 'Morgenjournal'}, 'Küche', [], True],
    'vacuum.robbi': ['docked', {'friendly_name': 'Robbi'}, 'Wohnzimmer', ['Staubsauger'], True],
    'switch.kaffeemaschine': ['on', {'friendly_name': 'Kaffeemaschine'}, 'Küche', [], True],
    'scene.gute_nacht': ['2026-12-01T22:00:00+00:00', {'friendly_name': 'Gute Nacht'}, '', [],
                         True],
    # A doorbell as Home Assistant has them since 2023.8, and the camera beside it.
    'event.haustuer_klingel': ['2026-12-01T18:00:00.000+00:00',
                               {'friendly_name': 'Haustür Klingel', 'device_class': 'doorbell',
                                'event_types': ['ring'], 'event_type': 'ring'},
                               'Flur', [], False],
    'camera.haustuer': ['idle', {'friendly_name': 'Haustür Kamera'}, 'Flur', [], False],
    'todo.einkaufsliste': ['2', {'friendly_name': 'Einkaufsliste'}, '', [], False],
    'todo.baumarkt': ['1', {'friendly_name': 'Baumarkt'}, '', [], False],
}

# The to-do lists' items: uid, summary, status.
TODO = {
    'todo.einkaufsliste': [{'uid': 'a1', 'summary': 'Milch', 'status': 'needs_action'},
                           {'uid': 'a2', 'summary': 'Brot', 'status': 'needs_action'},
                           {'uid': 'a3', 'summary': 'Kaffee', 'status': 'completed'}],
    'todo.baumarkt': [{'uid': 'b1', 'summary': 'Schrauben', 'status': 'needs_action'}],
}

# --en: the same house in English, for the English test questions.
ENGLISH = {'Wohnzimmer': 'Living room', 'Küche': 'Kitchen', 'Flur': 'Hallway',
           'Schlafzimmer': 'Bedroom', 'Erdgeschoss': 'Ground floor',
           'Obergeschoss': 'Upper floor', 'Deckenlampe': 'Ceiling light',
           'Großes Licht': 'Big light', 'Stehlampe': 'Floor lamp',
           'Schlafzimmer Licht': 'Bedroom light', 'Flurlicht': 'Hallway light',
           'Kellerlicht': 'Basement light', 'Heizung Wohnzimmer': 'Living room heating',
           'Heizung Schlafzimmer': 'Bedroom heating', 'Rollo Wohnzimmer': 'Living room blind',
           'Garagentor': 'Garage door', 'Haustür': 'Front door',
           'Fenster Küche': 'Kitchen window', 'Fenster Schlafzimmer': 'Bedroom window',
           'Außentemperatur': 'Outside temperature', 'Küchenradio': 'Kitchen radio',
           'Morgenjournal': 'Morning news', 'Staubsauger': 'Vacuum',
           'Kaffeemaschine': 'Coffee machine', 'Gute Nacht': 'Good night',
           'Haustür Klingel': 'Front door bell', 'Haustür Kamera': 'Front door camera',
           'Einkaufsliste': 'Shopping list', 'Baumarkt': 'Hardware store', 'Milch': 'Milk',
           'Brot': 'Bread', 'Kaffee': 'Coffee', 'Schrauben': 'Screws'}
if '--en' in sys.argv:
    sys.argv.remove('--en')
    FLOORS = {ENGLISH.get(k, k): ENGLISH.get(v, v) for k, v in FLOORS.items()}
    for v in STATES.values():
        for key in ('friendly_name', 'media_title'):
            if key in v[1]:
                v[1][key] = ENGLISH.get(v[1][key], v[1][key])
        v[2] = ENGLISH.get(v[2], v[2])
        v[3] = [ENGLISH.get(a, a) for a in v[3]]
    for items in TODO.values():
        for i in items:
            i['summary'] = ENGLISH.get(i['summary'], i['summary'])

NEW_STATE = {'turn_on': 'on', 'turn_off': 'off', 'lock': 'locked', 'unlock': 'unlocked',
             'open_cover': 'open', 'close_cover': 'closed', 'start': 'cleaning',
             'return_to_base': 'returning', 'media_pause': 'paused', 'media_play': 'playing'}


def state_json(k):
    v = STATES[k]
    return {'entity_id': k, 'state': v[0], 'attributes': v[1]}


def apply(domain, service, data):
    """A service call: changes what it names, as Home Assistant would."""
    ids = data.get('entity_id', [])
    ids = ids if isinstance(ids, list) else [i.strip() for i in str(ids).split(',')]
    done = []
    for e in ids:
        if e not in STATES or e == 'light.flur':
            continue
        v = STATES[e]
        if service == 'toggle':
            v[0] = 'off' if v[0] == 'on' else 'on'
        elif service in NEW_STATE:
            v[0] = NEW_STATE[service]
        if 'brightness_pct' in data:
            v[1]['brightness'] = round(int(data['brightness_pct']) * 255 / 100)
        if 'temperature' in data:
            v[1]['temperature'] = data['temperature']
        if 'position' in data:
            v[1]['current_position'] = data['position']
            v[0] = 'closed' if int(data['position']) == 0 else 'open'
        done.append(e)
    return done


def todo(service, data):
    """A to-do service: the items it answers (get_items), else what it changed."""
    e = data.get('entity_id')
    e = e[0] if isinstance(e, list) else e
    items = TODO.get(e)
    if items is None:
        return None
    which = data.get('item')
    which = which if isinstance(which, list) else [which]

    def hit(i):
        return i['uid'] in which or i['summary'] in which
    if service == 'get_items':
        return {e: {'items': items}}
    if service == 'add_item':
        items.append({'uid': 'n%d' % (len(items) + 100), 'summary': data['item'],
                      'status': 'needs_action'})
    elif service == 'update_item':
        for i in items:
            if hit(i):
                i['status'] = data.get('status', i['status'])
                i['summary'] = data.get('rename', i['summary'])
    elif service == 'remove_item':
        items[:] = [i for i in items if not hit(i)]
    elif service == 'remove_completed_items':
        items[:] = [i for i in items if i['status'] != 'completed']
    STATES[e][0] = str(sum(1 for i in items if i['status'] == 'needs_action'))
    return None


def picture(n):
    """A 320x180 PNG: a dark door with a light bar that moves each time it is asked."""
    w, h = 320, 180
    rows = []
    for y in range(h):
        row = bytearray([0])
        for x in range(w):
            r, g, b = 36, 39, 31
            if 110 <= x < 210 and 30 <= y < 180:
                r, g, b = 90, 70, 50
            if abs(x - (n * 23) % w) < 6:
                r, g, b = 138, 163, 102
            row += bytes((r, g, b))
        rows.append(bytes(row))

    def chunk(kind, data):
        c = struct.pack('>I', len(data)) + kind + data
        return c + struct.pack('>I', zlib.crc32(kind + data) & 0xffffffff)
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(b''.join(rows))) + chunk(b'IEND', b''))


# The live connections: (handler, subscription id, entity ids) each.
WATCHERS = []
WATCH_LOCK = threading.Lock()
PICTURES = [0]


def ring():
    """The doorbell rings: a new time stamp, told to whoever watches it."""
    now = datetime.datetime.now(datetime.timezone.utc).isoformat()
    STATES['event.haustuer_klingel'][0] = now
    with WATCH_LOCK:
        for handler, sub, ids in list(WATCHERS):
            if 'event.haustuer_klingel' in ids:
                try:
                    handler.ws_send({'id': sub, 'type': 'event', 'event': {
                        'c': {'event.haustuer_klingel': {'+': {'s': now, 'lc': 0}}}}})
                except OSError:
                    WATCHERS.remove((handler, sub, ids))
    sys.stderr.write('RING %s\n' % now)
    sys.stderr.flush()


def by_name(args):
    """The exposed entities an intent names: by name or alias, area, floor and domain."""
    def same(a, b):
        return a.strip().lower() == b.strip().lower()
    domains = args.get('domain') or []
    domains = domains if isinstance(domains, list) else [domains]
    hits = []
    for k, v in STATES.items():
        if not v[4]:
            continue
        if domains and k.split('.')[0] not in domains:
            continue
        if args.get('name') and not any(same(args['name'], n) for n in [v[1]['friendly_name']]
                                         + v[3]):
            continue
        if args.get('area') and not same(args['area'], v[2]):
            continue
        if args.get('floor') and not same(args['floor'], FLOORS.get(v[2], '')):
            continue
        hits.append(k)
    return hits


def live_context():
    """GetLiveContext as Home Assistant words it: YAML of the exposed entities."""
    out = ['Live Context: An overview of the areas and the devices in this smart home:']
    for k, v in STATES.items():
        if not v[4]:
            continue
        names = ', '.join([v[1]['friendly_name']] + v[3])
        out.append("- names: %s\n  domain: %s\n  state: '%s'" % (names, k.split('.')[0], v[0]))
        if v[2]:
            out.append('  areas: %s' % v[2])
    return '\n'.join(out)


# Named as Home Assistant's newer versions do ("intent__HassTurnOn"); older ones leave the
# namespace off. All its tools are marked destructive, as Home Assistant's are.
INTENT_SERVICE = {'intent__HassTurnOn': 'turn_on', 'intent__HassTurnOff': 'turn_off',
                  'light__HassLightSet': 'turn_on'}
MARKS = {'readOnlyHint': False, 'destructiveHint': True}
TOOLS = [
    {'name': 'homeassistant__GetLiveContext', 'annotations': MARKS, 'description': 'Provides real-time information about the CURRENT'
     ' state, value, or mode of devices, sensors, entities, or areas.',
     'inputSchema': {'type': 'object', 'properties': {}}},
] + [{'name': n, 'annotations': MARKS, 'description': n, 'inputSchema': {'type': 'object', 'properties': {
    'name': {'type': 'string'}, 'area': {'type': 'string'}, 'floor': {'type': 'string'},
    'domain': {'type': 'array', 'items': {'type': 'string'}},
    'brightness': {'type': 'integer'}}}} for n in INTENT_SERVICE]


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def reply(self, code, body, kind='application/json', headers=()):
        data = (body if isinstance(body, str) else json.dumps(body, ensure_ascii=False)).encode()
        self.send_response(code)
        self.send_header('Content-Type', kind)
        self.send_header('Content-Length', str(len(data)))
        for h in headers:
            self.send_header(*h)
        self.end_headers()
        self.wfile.write(data)

    def authorised(self):
        if self.headers.get('Authorization') != 'Bearer test':
            self.reply(401, {'message': 'Unauthorized'})
            return False
        return True

    # ---------------------------------------------------------------- WebSocket

    def ws_send(self, msg):
        data = json.dumps(msg, ensure_ascii=False).encode()
        head = bytes([0x81])
        if len(data) < 126:
            head += bytes([len(data)])
        elif len(data) < 65536:
            head += bytes([126]) + struct.pack('>H', len(data))
        else:
            head += bytes([127]) + struct.pack('>Q', len(data))
        self.wfile.write(head + data)
        self.wfile.flush()

    def ws_receive(self):
        while True:
            b0, b1 = self.rfile.read(2)
            n = b1 & 0x7f
            if n == 126:
                n = struct.unpack('>H', self.rfile.read(2))[0]
            elif n == 127:
                n = struct.unpack('>Q', self.rfile.read(8))[0]
            mask = self.rfile.read(4) if b1 & 0x80 else b'\0\0\0\0'
            data = bytes(c ^ mask[i % 4] for i, c in enumerate(self.rfile.read(n)))
            if b0 & 0x0f == 0x8:
                return None
            if b0 & 0x0f == 0x1:
                return json.loads(data)

    def websocket(self):
        accept = base64.b64encode(hashlib.sha1((self.headers['Sec-WebSocket-Key']
            + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').encode()).digest()).decode()
        self.send_response(101)
        self.send_header('Upgrade', 'websocket')
        self.send_header('Connection', 'Upgrade')
        self.send_header('Sec-WebSocket-Accept', accept)
        self.end_headers()
        self.wfile.flush()
        self.close_connection = True
        with WATCH_LOCK:
            self.ws_send({'type': 'auth_required', 'ha_version': 'stand-in'})
        msg = self.ws_receive()
        if not msg or msg.get('access_token') != 'test':
            with WATCH_LOCK:
                self.ws_send({'type': 'auth_invalid', 'message': 'Invalid access token'})
            return
        with WATCH_LOCK:
            self.ws_send({'type': 'auth_ok', 'ha_version': 'stand-in'})
        sys.stderr.write('WS connected\n')
        sys.stderr.flush()
        try:
            while True:
                msg = self.ws_receive()
                if msg is None:
                    break
                with WATCH_LOCK:
                    if msg.get('type') == 'ping':
                        self.ws_send({'id': msg['id'], 'type': 'pong'})
                    elif msg.get('type') == 'subscribe_entities':
                        ids = [i for i in msg.get('entity_ids', []) if i in STATES]
                        self.ws_send({'id': msg['id'], 'type': 'result', 'success': True,
                                      'result': None})
                        self.ws_send({'id': msg['id'], 'type': 'event', 'event': {'a': {
                            i: {'s': STATES[i][0], 'a': STATES[i][1]} for i in ids}}})
                        WATCHERS.append((self, msg['id'], ids))
                        sys.stderr.write('WS subscribe %s\n' % ids)
                        sys.stderr.flush()
                    else:
                        self.ws_send({'id': msg.get('id'), 'type': 'result', 'success': False,
                                      'error': {'code': 'unknown_command'}})
        except (OSError, ValueError):
            pass
        finally:
            with WATCH_LOCK:
                WATCHERS[:] = [w for w in WATCHERS if w[0] is not self]
            sys.stderr.write('WS closed\n')
            sys.stderr.flush()

    def do_GET(self):
        if self.path == '/api/websocket' and 'websocket' in self.headers.get('Upgrade', '').lower():
            self.websocket()
            return
        if not self.authorised():
            return
        if self.path.startswith('/api/camera_proxy/') and self.path[18:] in STATES:
            PICTURES[0] += 1
            data = picture(PICTURES[0])
            self.send_response(200)
            self.send_header('Content-Type', 'image/png')
            self.send_header('Content-Length', str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        elif self.path == '/api/states':
            self.reply(200, [state_json(k) for k in STATES])
        elif self.path.startswith('/api/states/') and self.path[12:] in STATES:
            self.reply(200, state_json(self.path[12:]))
        else:
            self.reply(404, {'message': 'Entity not found.'})

    def do_POST(self):
        if not self.authorised():
            return
        raw = self.rfile.read(int(self.headers.get('Content-Length', 0))) or b'{}'
        body = json.loads(raw)
        parts = self.path.split('?')[0].split('/')
        if self.path == '/api/template':
            # Whatever the template: what ON-FireAI's asks for, [id, area, floor] each.
            rows = [[k, v[2], FLOORS.get(v[2], '')] for k, v in STATES.items()]
            self.reply(200, json.dumps(rows, ensure_ascii=False), 'text/plain; charset=utf-8')
        elif self.path == '/test/ring':
            ring()
            self.reply(200, {'rang': True})
        elif len(parts) == 5 and parts[2] == 'services' and parts[3] == 'todo':
            answer = todo(parts[4], body)
            sys.stderr.write('CALL todo.%s %s\n' % (parts[4], json.dumps(body, ensure_ascii=False)))
            sys.stderr.flush()
            if parts[4] == 'get_items' and 'return_response' not in self.path:
                self.reply(400, {'message': 'Service call requires responses but caller did'
                                            ' not ask for responses'})
            elif answer is not None:
                self.reply(200, {'changed_states': [], 'service_response': answer})
            else:
                self.reply(200, [])
        elif len(parts) == 5 and parts[2] == 'services':
            done = apply(parts[3], parts[4], body)
            sys.stderr.write('CALL %s.%s %s -> %s\n' % (parts[3], parts[4],
                             json.dumps(body, ensure_ascii=False), done))
            sys.stderr.flush()
            self.reply(200, [state_json(k) for k in done])
        elif self.path == '/api/mcp/assist':
            self.mcp(body)
        else:
            self.reply(404, {'message': 'Not found'})

    def mcp(self, msg):
        method = msg.get('method', '')
        if 'id' not in msg:
            self.reply(202, '')
            return
        if method == 'initialize':
            result = {'protocolVersion': '2025-03-26', 'capabilities': {'tools': {}},
                      'serverInfo': {'name': 'home-assistant', 'version': 'stand-in'}}
        elif method == 'tools/list':
            result = {'tools': TOOLS}
        elif method == 'tools/call':
            name = msg['params']['name']
            args = msg['params'].get('arguments', {})
            sys.stderr.write('MCP %s %s\n' % (name, json.dumps(args, ensure_ascii=False)))
            sys.stderr.flush()
            if name == 'homeassistant__GetLiveContext':
                response = {'result': live_context()}
            else:
                hits = by_name(args)
                if not hits:
                    response = {'speech': {}, 'response_type': 'error',
                                'data': {'code': 'no_valid_targets'}}
                else:
                    data = {'entity_id': hits}
                    if 'brightness' in args:
                        data['brightness_pct'] = args['brightness']
                    done = apply('', INTENT_SERVICE[name], data)
                    response = {'speech': {}, 'response_type': 'action_done',
                                'data': {'success': [
                                    {'name': STATES[k][1]['friendly_name'], 'type': 'entity',
                                     'id': k} for k in done], 'failed': []}}
            result = {'content': [{'type': 'text', 'text': json.dumps(response,
                                                                      ensure_ascii=False)}]}
        else:
            self.reply(200, {'jsonrpc': '2.0', 'id': msg['id'],
                             'error': {'code': -32601, 'message': 'Method not found'}})
            return
        self.reply(200, {'jsonrpc': '2.0', 'id': msg['id'], 'result': result})


ThreadingHTTPServer(('127.0.0.1', int(sys.argv[1]) if len(sys.argv) > 1 else 8768),
                    Handler).serve_forever()
