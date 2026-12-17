/**
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Modified for Dosis: the database is opened on the "opfs-sahpool" VFS (works without COOP/COEP headers,
 * i.e. without cross-origin isolation) instead of sqlite3.oo1.OpfsDb ("opfs" VFS, needs SharedArrayBuffer).
 * sahpool allows ONE connection per origin: the page must hold the "dosis-db" Web Lock before starting
 * this worker. Errors carry SQLite's message only (never bound values). Control messages: see below.
 */

import sqlite3InitModule from '@sqlite.org/sqlite-wasm';

let sqlite3 = null;
let pool = null; // OpfsSAHPoolUtil
let initError = null;

// Maps to track active database connections and prepared statements by their unique IDs.
const databases = new Map(); // stores databaseId -> SQLiteDbObject
const statements = new Map(); // stores statementId -> SQLiteStatementObject

// Counters to generate unique IDs for new database connections and statements.
let nextDatabaseId = 0;
let nextStatementId = 0;

function openRequest(id, requestData) {
    if (initError) {
        postMessage({'id': id, error: initError});
        return;
    }
    try {
        const newDatabaseId = nextDatabaseId++;
        const newDatabase = new pool.OpfsSAHPoolDb("/" + requestData.fileName.replace(/^\/+/, ""));
        databases.set(newDatabaseId, newDatabase);
        postMessage({'id': id, data: {'databaseId': newDatabaseId}});
    } catch (error) {
        postMessage({'id': id, error: error.message});
    }
}

function prepareRequest(id, requestData) {
    try {
        const newStatementId = nextStatementId++;
        const resultData = {
            'statementId': newStatementId,
            'parameterCount': 0,
            'columnNames': []
        };
        const database = databases.get(requestData.databaseId);
        if (!database) {
            postMessage({'id': id, error: "Invalid database ID: " + requestData.databaseId});
            return;
        }
        const statement = database.prepare(requestData.sql);
        statements.set(newStatementId, statement);
        resultData.parameterCount = sqlite3.capi.sqlite3_bind_parameter_count(statement);
        for (let i = 0; i < statement.columnCount; i++) {
            resultData.columnNames.push(sqlite3.capi.sqlite3_column_name(statement, i));
        }
        postMessage({'id': id, data: resultData});
    } catch (error) {
        postMessage({'id': id, error: error.message});
    }
}

function stepRequest(id, requestData) {
    const statement = statements.get(requestData.statementId);
    if (!statement) {
        postMessage({'id': id, error: "Invalid statement ID: " + requestData.statementId});
        return;
    }
    try {
        const resultData = {
            'rows': [],
            'columnTypes': []
        };
        statement.reset();
        statement.clearBindings();
        for (let i = 0; i < requestData.bindings.length; i++) {
            statement.bind(i + 1, requestData.bindings[i]);
        }
        while (statement.step()) {
            if (!resultData.columnTypes.length) {
                for (let i = 0; i < statement.columnCount; i++) {
                    resultData.columnTypes.push(sqlite3.capi.sqlite3_column_type(statement, i));
                }
            }
            resultData.rows.push(statement.get([]));
        }
        postMessage({'id': id, data: resultData});
    } catch (error) {
        postMessage({'id': id, error: error.message});
    }
}

function closeRequest(id, requestData) {
    if (requestData.statementId !== undefined && requestData.statementId != null) {
        const statement = statements.get(requestData.statementId);
        if (!statement) {
            postMessage({'id': id, error: "Invalid statement ID: " + requestData.statementId});
            return;
        }
        try {
            statement.finalize();
            statements.delete(requestData.statementId);
        } catch (error) {
            postMessage({'id': id, error: error.message});
        }
    }

    if (requestData.databaseId !== undefined && requestData.databaseId != null) {
        const database = databases.get(requestData.databaseId);
        if (!database) {
            postMessage({'id': id, error: "Invalid database ID: " + requestData.databaseId});
            return;
        }
        try {
            database.close();
            databases.delete(requestData.databaseId);
        } catch (error) {
            postMessage({'id': id, error: error.message});
        }
    }
}

// A map that links command names (strings) to their respective handler functions.
const commandMap = {
    'open': openRequest,
    'prepare': prepareRequest,
    'step': stepRequest,
    'close': closeRequest,
};

function handleMessage(e) {
    const requestMsg = e.data;
    if (!Object.hasOwn(requestMsg, 'data') && requestMsg.data == null) {
        postMessage(
            {'id': requestMsg.id, 'error': "Invalid request, missing 'data'."}
        );
        return;
    }
    if (!Object.hasOwn(requestMsg.data, 'cmd') && requestMsg.data.cmd == null) {
        postMessage(
            {'id': requestMsg.id, 'error': "Invalid request, missing 'cmd'."}
        );
        return;
    }
    const command = requestMsg.data.cmd;
    const requestHandler = commandMap[command];
    if (requestHandler) {
        requestHandler(requestMsg.id, requestMsg.data);
    } else {
        postMessage(
            {'id': requestMsg.id, 'error': "Invalid request, unknown command: '" + command + "'."}
        );
    }
}

const messageQueue = [];

// Page -> worker control messages (not part of the androidx protocol). The driver owns the page side's
// `onmessage`, so every control message carries its own MessagePort for the reply:
//  - dosis-ready: answers after init: {error: null} or {error: "<CODE>: <ErrorName>"} (no other details);
//  - dosis-pause: closes every connection and pauses the VFS (releases the OPFS access handles) so another tab
//    can take over ("Use here"), before the page is hidden/frozen;
//  - dosis-wipe: closes everything and removes the VFS directory with every database ("Delete Dosis data").
let ready = null;
const readyPromise = new Promise(resolve => { ready = resolve; });

function closeAll() {
    for (const statement of statements.values()) { try { statement.finalize(); } catch (e) { /* closing anyway */ } }
    for (const db of databases.values()) { try { db.close(); } catch (e) { /* closing anyway */ } }
    databases.clear(); statements.clear();
}

async function handleControl(msg) {
    const port = msg.port;
    const reply = (data) => { if (port) port.postMessage(data); };
    await readyPromise;
    if (msg.type === 'dosis-ready') {
        reply({'error': initError});
    } else if (msg.type === 'dosis-pause') {
        closeAll();
        try { if (pool) pool.pauseVfs(); } catch (e) { /* already paused */ }
        reply({'error': null});
    } else if (msg.type === 'dosis-wipe') {
        closeAll();
        let error = null;
        try { if (pool) await pool.removeVfs(); } catch (e) { error = 'WIPE_FAILED: ' + (e && e.name ? e.name : 'Error'); }
        reply({'error': error});
    } else {
        reply({'error': 'UNKNOWN_CONTROL'});
    }
}

onmessage = (e) => {
    if (e.data && typeof e.data.type === 'string' && e.data.type.startsWith('dosis-')) { handleControl(e.data); return; }
    if (!sqlite3) messageQueue.push(e); else handleMessage(e);
};

// SQLite's own console output is silenced: logs carry codes only (never SQL text or values).
sqlite3InitModule({print: () => {}, printErr: () => {}})
    .then(async instance => {
        try {
            pool = await instance.installOpfsSAHPoolVfs({ name: 'dosis' });
        } catch (error) {
            // e.g. NoModificationAllowedError: another tab still holds the access handles; or no OPFS at all.
            initError = 'OPFS_SAHPOOL_UNAVAILABLE: ' + (error && error.name ? error.name : 'Error');
        }
        sqlite3 = instance;
        ready();
        while (messageQueue.length > 0) {
            handleMessage(messageQueue.shift());
        }
    })
    .catch(error => {
        initError = 'SQLITE_INIT_FAILED: ' + (error && error.name ? error.name : 'Error');
        sqlite3 = {};
        ready();
        while (messageQueue.length > 0) handleMessage(messageQueue.shift());
    });
