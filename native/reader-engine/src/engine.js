import {createReader} from '@prose-reader/core';
import {from,of} from 'rxjs';
import {openReader} from './adapter.js';
window.ProseEngine={createReader,from,of};
if(window.READER_BOOK)openReader(createReader,window.READER_BOOK);
